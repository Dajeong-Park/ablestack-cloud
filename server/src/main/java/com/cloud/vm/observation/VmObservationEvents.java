// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.
package com.cloud.vm.observation;

import java.util.UUID;

import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.commons.codec.digest.DigestUtils;

import com.cloud.event.ActionEventUtils;
import com.cloud.event.EventTypes;
import com.cloud.event.EventVO;
import com.cloud.user.User;
import com.cloud.vm.dao.VmObservationDao.Current;
import com.cloud.vm.dao.VmObservationDao.Target;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Only the page transaction calls this class. Event storage failure aborts the ACK. */
class VmObservationEvents {
    void expire(Target target, ObjectNode data) {
        Current current = target.current;
        if (!"AVAILABLE".equals(current.availability) && !"UNAVAILABLE".equals(current.availability)) {
            return;
        }
        current.availability = "STALE";
        resetCounters(data);
        emit(target, data, EventTypes.EVENT_VM_OBSERVATION_STALE, EventVO.LEVEL_WARN,
                "가상머신의 최신 관측이 만료됐습니다. 수집 경로를 확인하세요.");
    }

    void advance(Target target, ObjectNode data, boolean resumed, boolean gap) {
        Current current = target.current;
        if (gap || resumed) {
            resetCounters(data);
        }
        if (resumed) {
            emit(target, data, EventTypes.EVENT_VM_OBSERVATION_RESUMED, EventVO.LEVEL_INFO,
                    "가상머신의 관측 자료 수신이 재개됐습니다.");
        }
        String decision = current.decision;
        int level = data.path("_level").asInt();
        if ("HEALTHY".equals(decision)) {
            data.put("_healthyAt", current.observedAt);
            data.put("_bad", 0);
            int healthy = Math.min(2, data.path("_good").asInt() + 1);
            data.put("_good", healthy);
            if (healthy == 2 && level > 0) {
                emit(target, data, EventTypes.EVENT_VM_OBSERVATION_CLEARED, EventVO.LEVEL_INFO,
                        "연속 두 차례 정상 관측을 확인해 기존 경고를 해제했습니다.");
                data.put("_level", 0);
                data.remove("_warning");
            }
            if (level == 0 || healthy == 2) {
                current.incidentRef = null;
            }
            return;
        }
        data.put("_good", 0);
        boolean delayed = "QMP_DEGRADED".equals(decision) || "GUEST_UNRESPONSIVE".equals(decision);
        int bad = delayed ? Math.min(2, data.path("_bad").asInt() + 1) : 0;
        data.put("_bad", bad);
        int next = severity(decision);
        if (next == 0) {
            return;
        }
        ensureIncident(current);
        if (next < level || (next == level && (next != 2 || decision.equals(data.path("_warning").asText())))) {
            return;
        }
        if (next == 1) {
            if (bad < 2) {
                return;
            }
            emit(target, data, EventTypes.EVENT_VM_OBSERVATION_DEGRADED, EventVO.LEVEL_WARN,
                    "QMP_DEGRADED".equals(decision) ? "QMP 응답 지연 중 가상머신 활동이 확인됐습니다." : "게스트 응답 지연이 계속됩니다.");
        } else if (next == 2) {
            emit(target, data, EventTypes.EVENT_VM_OBSERVATION_ATTENTION, EventVO.LEVEL_WARN,
                    "SUSPECT".equals(decision) ? "가상머신 실행 상태를 확인하세요." : "공유 경로 또는 디스크 지연을 확인하세요.");
        } else {
            emit(target, data, EventTypes.EVENT_VM_OBSERVATION_STOP_DETECTED, EventVO.LEVEL_ERROR,
                    "가상머신 실행 정지 신호가 감지됐습니다. 서비스 상태를 확인하세요.");
        }
        data.put("_level", next);
        data.put("_warning", decision);
    }

    private int severity(String decision) {
        switch (decision) {
            case "QMP_DEGRADED":
            case "GUEST_UNRESPONSIVE":
                return 1;
            case "SUSPECT":
            case "HOST_DEGRADED":
            case "STORAGE_DEGRADED":
            case "IO_STALLED":
                return 2;
            case "HANG_CONFIRMED":
                return 3;
            default:
                return 0;
        }
    }

    private void resetCounters(ObjectNode data) {
        data.put("_good", 0);
        data.put("_bad", 0);
    }

    private void ensureIncident(Current current) {
        if (current.incidentRef == null) {
            current.incidentRef = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
    }

    private void emit(Target target, ObjectNode data, String type, String level, String message) {
        Current current = target.current;
        ensureIncident(current);
        String key = DigestUtils.sha256Hex(target.uuid + ":" + current.generationHash + ":" + current.lastEventId + ":" + type);
        if (key.equals(data.path("_transition").asText())) {
            return;
        }
        String description = "[" + current.incidentRef + "] " + message + " (" + key.substring(0, 16) + ")";
        publish(target, type, level, description);
        data.put("_transition", key);
    }

    void publish(Target target, String type, String level, String description) {
        Long eventId = ActionEventUtils.onCompletedActionEvent(User.UID_SYSTEM, target.accountId, level, type,
                description, target.vmId, ApiCommandResourceType.VirtualMachine.toString(), 0);
        if (eventId == null || eventId <= 0) {
            throw new IllegalStateException("VM observation event was not persisted");
        }
    }
}
