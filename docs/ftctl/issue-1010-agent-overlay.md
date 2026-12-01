<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Mold Agent 모듈 배포

Agent를 멈춘 동안 다른 systemd 호출자가 시작할 수 없도록 임시 마스크를 사용합니다. 기존 단위 파일, 영구 자동 시작 정책, libvirt와 게스트를 유지하는 절차입니다.

## 사전 준비

WSL ext4에서 변경 Maven 모듈을 빌드한 뒤 현재 호스트의 JAR을 기준으로 변경 엔트리가 포함된 candidate.jar를 준비합니다. 파일을 전송할 배포 디렉터리는 root 전용 권한의 새 디렉터리로 만듭니다. Agent가 활성 상태인지, 해당 호스트에서 동일한 패키지 배포가 진행 중인지 확인합니다.

배포 디렉터리에 도구, candidate.jar, 다음 형식의 manifest.json을 전송합니다. 엔트리는 변경된 파일의 SHA256입니다.

~~~json
{
  "baseline_sha256": "<설치 JAR의 SHA256>",
  "candidate_sha256": "<후보 JAR의 SHA256>",
  "entries": {
    "com/cloud/agent/api/FtctlDrStatusAnswer.class": "<변경 클래스의 SHA256>"
  }
}
~~~

## 적용과 복구

Agent 호스트에서 다음과 같이 설치합니다. systemd가 실행을 관리하므로 운영자 SSH 연결이 끊겨도 실행 상태는 journal에서 확인할 수 있습니다.

~~~bash
systemd-run --wait --collect --unit=mold-agent-overlay-deploy \
  /usr/bin/python3 "$STAGE/deploy-mold-agent-overlay.py" \
  --stage "$STAGE" --jar "$INSTALLED_AGENT_JAR"
~~~

도구는 유닛별 잠금, 설치 JAR의 기준 해시, 엔트리 검사와 백업을 검증합니다. /run에 이번 실행의 임시 마스크를 만든 뒤 systemd에서 실제 적용 여부를 확인합니다. PID와 중지 작업이 종료된 상태에서 JAR을 교체합니다. 소유한 마스크를 해제하고 Agent를 시작한 뒤 동일 프로세스와 파일 해시를 확인합니다. 운영자는 Mold에서 호스트가 Up으로 다시 연결되는지 확인합니다.

교체나 시작 중 문제가 생기면 백업 또는 다른 운영자가 적용한 버전의 소유권을 확인합니다. 이번 배포가 반영한 후보가 그대로 있으면 백업을 복원한 뒤 자체 마스크를 해제하고 Agent를 시작합니다. systemd가 TERM 또는 INT를 보내도 이 경로를 사용합니다. 기록은 배포 디렉터리의 agent-deployment.jsonl과 Agent 서비스 journal에 남습니다.

프로세스가 강제 종료됐을 때는 배포 기록에서 마지막 단계와 백업 해시를 확인하고, 현재 JAR가 두 해시 중 어느 버전인지 확인합니다. 이번 배포가 만든 마스크인지 확인된 경우에만 런타임 마스크를 해제하고 Agent 시작과 Mold 연결을 확인합니다.

## 경합 경로

Rocky용 Agent RPM의 post-transaction 단계는 Agent를 시작하거나 재시작합니다. 부분 배포가 완료된 뒤 예정된 RPM 작업을 시작합니다. 31·32의 설치 상태에서 자동 재시작 설정과 비활성 rolling-maintenance 및 watchdog 상태를 확인했습니다. 과거 경합의 요청 주체를 식별할 로그는 보존 기간 이전 기록이었습니다. 격리 서비스에서는 동시 StartUnit 호출로 중지 작업 취소를 재현했습니다.
