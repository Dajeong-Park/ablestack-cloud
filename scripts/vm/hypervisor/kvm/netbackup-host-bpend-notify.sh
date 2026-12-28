#!/bin/bash

# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck disable=SC1091
source "${SCRIPT_DIR}/netbackup-host-common.sh"

usage() {
  cat <<'EOF'
Usage:
  netbackup-host-bpend-notify.sh [policy] [schedule] [client] [status]

Environment overrides:
  STATE_ROOT       Default: /var/lib/ablestack/netbackup
  LOG_FILE         Default: /var/log/cloudstack/agent/agent.log
  JOB_STATUS       Client-side bpbkar result code. 0 alone is not treated as full-job success by default.
  NETBACKUP_SUCCESS_CONFIRM_CMD Optional command that returns 0 only when the NetBackup job is fully successful.
  NETBACKUP_JOB_ID Optional NetBackup job id for bpdbjobs validation when bpdbjobs is available.
  NETBACKUP_REQUIRE_JOB_SUCCESS Default: true
  NETBACKUP_COMMIT_ON_CLIENT_STATUS_ZERO Default: false
  POLICY_NAME
  SCHEDULE_NAME
  CLIENT_NAME
EOF
}

cleanup_runtime_backup_paths() {
  local removed=0
  local backup_path=""
  local vm_id="" bootstrap_id=""
  local cleanup_failed=0
  local references
  references="$(list_runtime_success_vm_refs)" || return 1

  while IFS=$'\t' read -r vm_id backup_path bootstrap_id; do
    [[ -z "${backup_path}" ]] && continue
    if [[ -n "$bootstrap_id" || -f "${backup_path}/.volume-bootstrap" ]]; then
      bootstrap_id="${bootstrap_id:-$(cat -- "${backup_path}/.volume-bootstrap")}"
      python3 "${SCRIPT_DIR}/thirdparty_bootstrap.py" retire --payload-root "${NETBACKUP_PARENT_PAYLOAD_PATH}" \
        --backup-uuid "$bootstrap_id" || return 1
      log -ne "Volume pipeline owns staging cleanup for ${backup_path}"
      continue
    fi
    # Check the boundary before rm, including a retry whose directory has
    # already disappeared. An unrelated path in a damaged receipt is preserved.
    python3 - "$backup_path" "$BACKUP_STAGING_ROOT" "${SCRIPT_DIR}" <<'PY' || return 1
import sys
sys.path.insert(0, sys.argv[3])
from backup_durability import checked_paths
checked_paths(sys.argv[1], sys.argv[2])
PY
    if [[ -e "${backup_path}" ]]; then
      if rm -rf "${backup_path}"; then
        netbackup_durability deleted "$backup_path" "$BACKUP_STAGING_ROOT" || return 1
        removed=$((removed + 1))
        log -ne "Removed NetBackup staged backup path ${backup_path}"
      else
        cleanup_failed=1
        log -ne "Failed to remove NetBackup staged backup path ${backup_path}"
      fi
    else
      netbackup_durability deleted "$backup_path" "$BACKUP_STAGING_ROOT" || return 1
      log -ne "NetBackup staged backup path not found, skipping cleanup: ${backup_path}"
    fi
  done <<< "$references"

  builtin echo "${removed}"
  return "${cleanup_failed}"
}

update_netbackup_backup_ids() {
  local updated=0
  local vm_id=""
  local backup_path=""
  local response=""
  local member_count=0
  local bootstrap_id=""
  local references
  references="$(list_runtime_success_vm_refs)" || return 1
  local final_status="${1:-BackedUp}"

  member_count="$(read_runtime_count "success_count" 2>/dev/null || echo 0)"
  [[ "${member_count}" =~ ^[0-9]+$ ]] || member_count=0

  while IFS=$'\t' read -r vm_id backup_path bootstrap_id; do
    [[ -z "${vm_id}" || -z "${backup_path}" ]] && continue
    if [[ -n "$bootstrap_id" || -f "${backup_path}/.volume-bootstrap" ]]; then
      log -ne "Volume pipeline owns artifact catalog completion for ${backup_path}"
      continue
    fi
    [[ -n "${BACKUP_ID:-}" ]] || fail "NetBackup BACKUP_ID is empty; cannot update backup_details"
    if ! response="$(invoke_mold_api "POST" "${MOLD_CREATE_BACKUP_API_URL}" "updateNetBackup" \
      "virtualmachineid" "${vm_id}" \
      "backupid" "${BACKUP_ID}" \
      "externalid" "${backup_path}" \
      "status" "${final_status}" \
      "membercount" "${member_count}" \
      "policyid" "${POLICY_NAME}")"; then
      log -ne "Failed to update NetBackup backup details vmId=${vm_id} backupId=${BACKUP_ID} backupPath=${backup_path} status=${final_status} memberCount=${member_count} policyName=${POLICY_NAME}"
      fail "Failed to update NetBackup backup details for vmId=${vm_id} backupId=${BACKUP_ID} backupPath=${backup_path} status=${final_status}"
    fi
    updated=$((updated + 1))
    log -ne "Updated NetBackup backup details vmId=${vm_id} backupId=${BACKUP_ID} backupPath=${backup_path} status=${final_status} memberCount=${member_count} policyName=${POLICY_NAME}"
  done <<< "$references"

  builtin echo "${updated}"
}

resolve_status() {
  local candidate
  if [[ -n "${JOB_STATUS}" ]]; then
    builtin echo "${JOB_STATUS}"
    return
  fi

  for candidate in "$@"; do
    if [[ "${candidate}" =~ ^[0-9]+$ ]]; then
      JOB_STATUS="${candidate}"
    fi
  done

  if [[ -z "${JOB_STATUS}" ]]; then
    JOB_STATUS=0
  fi

  builtin echo "${JOB_STATUS}"
}

if [[ "${1:-}" == "-h" || "${1:-}" == "--help" ]]; then
  usage
  exit 0
fi

incoming_backup_id="${BACKUP_ID:-}"
incoming_job_id="${NETBACKUP_JOB_ID:-}"
resolve_context "${1:-}" "${2:-}" "${3:-}" ""
if [[ "${SCHEDULE_NAME}" == mold-transfer || "${POLICY_NAME}" =~ ^ABLESTACK-[[:xdigit:]-]{36}-(metadata|[[:xdigit:]-]{36})$ ]]; then
  exit 0
fi
JOB_STATUS="$(resolve_status "$@")"
if ! BACKUP_ID="$incoming_backup_id" NETBACKUP_JOB_ID="$incoming_job_id" \
    python3 "${SCRIPT_DIR}/netbackup_hook_runner.py" accept-post --context "$CONTEXT_KEY"; then
  log -ne "Skipping NetBackup POST from another or unconfirmed client attempt; saved context and payloads are preserved"
  exit 0
fi
if [[ "$JOB_STATUS" != 0 && -n "$incoming_backup_id" ]] && \
    BACKUP_ID="$incoming_backup_id" NETBACKUP_JOB_ID="$incoming_job_id" \
    python3 "${SCRIPT_DIR}/netbackup_hook_runner.py" request-stop --context "$CONTEXT_KEY" --status "$JOB_STATUS"; then
  log -ne "NetBackup POST requested termination of its matching PRE; preserving context and Mold-owned staging"
  exit 0
fi
if [[ "$JOB_STATUS" == 73 || "$JOB_STATUS" == 74 ]]; then
  log -ne "Skipping NetBackup POST for failed/timed-out PRE status=${JOB_STATUS}; preserving prior context and Mold-owned staging"
  exit 0
fi
supervise_netbackup_hook POST "${BASH_SOURCE[0]}" "$@"
ensure_runtime_dirs
cleanup_stale_transient_state
cleanup_runtime_history
acquire_lock

if ! load_state_file "${CONTEXT_FILE}"; then
  fail "NetBackup post-backup cleanup could not find context state: ${CONTEXT_FILE}"
fi

if [[ -n "$incoming_backup_id" && "$incoming_backup_id" != "${BACKUP_ID:-}" ]] \
    || [[ -n "$incoming_job_id" && -n "${NETBACKUP_JOB_ID:-}" && "$incoming_job_id" != "$NETBACKUP_JOB_ID" ]]; then
  log -ne "Skipping NetBackup POST because its Job/Backup ID differs from the saved context; no previous backup is modified"
  exit 0
fi

BACKUP_ID="${BACKUPID:-${BACKUP_ID:-}}"
load_policy_schedule_config
SESSION_TIMESTAMP="${SESSION_TIMESTAMP:-$(generate_timestamp)}"
log -ne "NetBackup post-backup finalize start policy=${POLICY_NAME} schedule=${SCHEDULE_NAME} client=${CLIENT_NAME} status=${JOB_STATUS}"
initialize_runtime_cache
runtime_kind="$(classify_netbackup_post_runtime)" || fail "NetBackup POST runtime is unconfirmed; context and payloads are preserved"
persist_netbackup_state

if [[ "$runtime_kind" == empty ]]; then
  update_runtime_status "NBU_NO_TARGET_FINALIZED"
  finish_netbackup_context
  log -ne "NetBackup post-backup finalize complete status=${JOB_STATUS} targets=0; no payload synchronization or catalog update required"
  exit 0
fi

if [[ "$runtime_kind" == finalized ]]; then
  finish_netbackup_context
  log -ne "NetBackup post-backup finalize complete status=${JOB_STATUS}; repeated POST completed state cleanup only"
  exit 0
fi

if netbackup_job_success_confirmed; then
  log -ne "NetBackup success confirmed"
  if removed_count="$(cleanup_runtime_backup_paths)"; then
    cleanup_status=0
  else
    cleanup_status=$?
  fi
  if [[ "${cleanup_status}" -eq 0 ]]; then
    updated_count="$(update_netbackup_backup_ids BackedUp)"
    log -ne "NetBackup metadata update complete count=${updated_count} backupId=${BACKUP_ID}"
    update_runtime_status "NBU_CLIENT_SUCCESS_CLEANED"
    log -ne "NetBackup cleanup complete removed=${removed_count}"
  else
    update_runtime_status "NBU_CLIENT_SUCCESS_CLEANUP_ERROR"
    persist_netbackup_state
    fail "NetBackup cleanup or durability check failed; context is preserved for retry"
  fi
else
  update_runtime_status "NBU_CLIENT_RESULT_UNCONFIRMED"
  persist_netbackup_state
  fail "NetBackup success is not confirmed (client status=${JOB_STATUS}); context, catalog and payloads are preserved"
fi

finish_netbackup_context

log -ne "NetBackup post-backup finalize complete status=${JOB_STATUS}"
