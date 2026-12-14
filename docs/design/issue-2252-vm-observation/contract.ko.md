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

# KVM 사용자 VM 관측 계약 v1

적용 대상은 [#2253](https://github.com/ablecloud-team/ablestack-cloud/issues/2253), [#2254](https://github.com/ablecloud-team/ablestack-cloud/issues/2254), [#2261](https://github.com/ablecloud-team/ablestack-cloud/issues/2261)입니다. 입력은 [hangctl 7cdb52b의 생산자](https://github.com/dhslove/ablestack-qemu-exec-tools/blob/7cdb52b7a55b2708ec61cb877bcc21c426b57776/lib/hangctl/liveness.sh)입니다.

## 경계

- KVM Agent가 시작할 때 `StartupRoutingCommand.hostDetails`에 `vm.observation.version=1`을 알립니다. 관리 서버는 해당 버전이 확인되고 명시적으로 수집이 허용된 호스트에만 요청합니다. 미지원 호스트의 전원 보고와 heartbeat는 계속 독립적으로 처리합니다.
- `GetVmObservationBatchCommand(ackEpoch, ackSequence)`는 커밋한 호스트 단위 확인 지점만 받습니다. 고정 경로 `/var/log/ablestack-vm-hangctl/events.log`와 바로 전 회전본, 호스트 부팅 ID·가동 시간, 기본 설정 파일의 정적 설정만 읽습니다. 커맨드, 계정, 파일 경로, kubeconfig를 입력받지 않습니다. UI 요청은 관리 서버의 저장값만 사용합니다.
- 운영 기준은 전역 `HANGCTL_AUTO_RECOVERY_ENABLED=0`, `HANGCTL_LIBVIRTD_RESTART_ENABLED=0`, VM 정책 `observe`입니다. Agent는 host의 기본 설정 파일에서 검증 가능한 리터럴만 읽습니다. 7cdb52b에서 생략된 자동 복구 설정의 기본값은 0입니다. 실행 중인 표본의 `mode`와 전역 설정을 모두 신뢰할 수 있을 때만 `observe`를 표시합니다. 정책 파일을 실행하거나 설정을 바꾸지 않습니다.
- 표본에서 자동 조치 가능 여부를 확정할 수 없으면 `unknown`입니다. `dry_run=0`은 모의 실행 여부만 뜻합니다. QMP 정상은 업무 서비스 회복을 보증하지 않습니다. `HANG_CONFIRMED`를 포함해 어떤 출력도 전원, HA, FT, 덤프, 신호, 호스트 재시작으로 연결하지 않습니다.

## JSONL 입력과 표본 결합

| 입력 | 자료형 및 필수 여부 | 검증·단위 |
|---|---|---|
| schema_version, event_id | 정수 2, 문자열 필수 | 전송 ID로 중복 제거. 원본 seq는 프로세스 안에서만 유효 |
| boot_id, boottime_ms | UUID 문자열, 0 이상 정수 필수 | 현재 호스트 부팅 ID와 일치, 부팅 후 경과 ms |
| scan_id, stage, event, result, dry_run | 문자열 | 같은 scan.start에서 시작한 정기 scan의 detect 이벤트. result=ok는 이벤트 처리 성공 |
| ts | ISO 8601 문자열 필수 | 시간대 포함. 원래 표시 시각을 보존하며 경과 시간은 boottime_ms 사용 |
| vm, vm_uuid, generation | VM 표본에서 필수 | 가져온 VM의 원래 이름도 허용합니다. 시스템 VM은 제외하며, UUID와 실행 세대(UUID:QEMU PID:시작틱)를 검증합니다. 소유권은 관리 서버에서 현재 배치와 VM 유형까지 대조합니다. |
| incident_id | 문자열 선택 | 사건에만 부여. 식별자가 없는 정상 표본도 수집 |
| mode, policy_version | 문자열 선택 | 누락·불명은 정책 미확인. 워커 검증에는 정책 해시 필수 |
| details | 객체 필수 | 원본의 숫자 문자열은 범위를 점검해 64비트 정수로 변환. 미검사·미지원·누락은 빈 값으로 유지 |
| sample_id, command, scope | 생산자 보완용 선택 필드 | 양쪽 sample_id 일치 여부 확인. check·act·모의 실행·재생·scope=focus 중간 표본 제외 |

`vm.decision.details.final`이 최신 판정입니다. 동일 부팅·스캔·VM UUID에서 보류 중인 `vm.activity` 한 건을 사용하고 VM 이름, 실행 세대, 정책, 모드, 사건과 표본 식별자 및 네트워크·디스크 상태가 일치하는지 대조합니다. 7cdb52b에는 고유 표본 ID가 없으므로 선행 활동과 판정 사이가 5초 이내인 경우만 결합합니다. 결합 후 선행 이벤트는 소비하며 이전 활동을 다음 판정에 다시 붙이지 않습니다.

`vm.operation_guard` 조기 반환은 검증된 UUID와 실행 세대가 있으면 `PROTECTED`, `STORAGE_DEGRADED` 또는 `UNKNOWN`으로 대응합니다. 7cdb52b가 식별자 확인 전 반환하면 특정 VM에 부착하지 않고 누락 건수에 포함합니다. 호스트 공통 경보를 특정 VM의 전원 변경으로 추론하지 않습니다.

## 배치 응답

| 응답 | 의미 |
|---|---|
| getResult(), getDetails() | 성공 OK 또는 EMPTY. 실패 BUSY, INVALID_ACK, SOURCE_MISSING, SOURCE_UNAVAILABLE. 미지원은 명령 전송 전 구분 |
| getEpoch(), getLastSequence() | Agent 수집 세대 UUID와 페이지의 마지막 호스트 순번. 빈 페이지에는 확정된 순번을 유지 |
| isGap(), getSkipped() | 최초·재동기화 구간 표시와 읽을 수 없었던 행 수. 빈 배치나 누락은 정상 표본이 아님 |
| getItemsJson() | 최대 100개, UTF-8 JSON 배열 256 KiB 이하. 원본 경로, 명령, 로그 본문, IP, 토큰은 제외 |

배열 원소는 아래 키로만 구성합니다. 숫자 0은 실제 관측 0일 때 사용합니다. 확인할 수 없는 선택 키는 생략합니다.

| 항목 | 키와 단위 |
|---|---|
| 내부 식별 및 전송 | `vm_uuid`, `boot_id`, `generation`, `event_id`, 선택 `incident_id`, Agent 순번 `seq`, 초기 요약 `bootstrap`(불리언) |
| 시각과 판정 | `observedat`(원래 ISO 시각), `boottime_ms`, `age_ms`, `decision`, `reason`, `effectivemode` |
| 제어 경로 | `qmp_rc`, `qmp_ms`, `failures`, `qmp_age`·`stopped_age`·`window`(초), `confirmations` |
| 게스트·공유 경로 | `qga`, `cpu`, `cpu_reason`, `vcpu_ran`, `shared`, `shared_reason`, `sample_ms` |
| TAP | `net_state`, `net_reason`, `net_rx_packets`, `net_tx_packets`, `net_rx_dropped`, `net_tx_dropped`(증분). RX가 VM 발신이며 TX는 VM 방향 유입 |
| 디스크 | `disk_state`, `disk_reason`, `disk_read_ops`, `disk_write_ops`(완료 증분), `disk_inflight`(대기 건수), `disk_await_ms`, `disk_aux`(0 또는 1). 보조 쓰기만으로 실행 진행을 추론하지 않음 |
| 워커 | `worker`, `worker_reason`, `worker_ready`(True·False·Unknown 문자열), `worker_age_ms`, `sample_count`, `lease_renewals` |
| 운영자용 | `diag_status`, `diag_missing`. 경로와 원문 진단 자료는 제외 |

### 연속성과 보관

한 호스트에서 한 건만 처리합니다. 수집기는 파일 식별자·완료 오프셋·직전 바이트를 대조합니다. 개행이 오기 전에는 행을 확정하지 않습니다. 손실 없는 회전은 기존 순번을 계속 쓰고, 복구할 수 없는 교체·절단이나 Agent 재기동 시 새 epoch에서 VM별 최신 기준값을 다시 보냅니다. 기준값은 과거 경고를 새로 발행할 근거가 아닙니다.

한 파일에서 한 번에 4 MiB까지 읽고 행당 64 KiB를 넘으면 제외합니다. 최근 전송 ID 16,384개, 최신 요약 및 미확인 관측 각 최대 4,096개, 관측 보관 1시간이 상한입니다. 상태 변화와 반복 판정은 순서대로 전송하고, 재동기화 때만 최신 상태로 합칩니다. 관리 서버가 커밋한 연속 순번까지 같은 epoch에서 확인해야 대기열을 비웁니다. 새 관리 서버가 ACK를 생략해도 가장 오래된 미확인 표본부터 재전달합니다. 재전달 시 같은 이벤트의 나이는 계속 증가합니다.

### 워커

생산자가 VM UUID·실행 세대·클러스터 UID·Node UID와 정책을 대조한 워커의 `workload=worker`, `mode=observe`, 유효한 정책 해시 및 결합된 활동 요약을 사용합니다. Agent가 이름·IP·Ready 여부로 바인딩을 만들지 않습니다. 접근 거부, API 중단, 공급자 자료 만료, 유지보수와 Lease 중단을 별도 사유로 보냅니다. 일반 VM에는 워커 값을 붙이지 않습니다.

분모는 같은 세대·정책·사건에서 유효한 워커 기준 표본으로 시작합니다. 새 갱신을 확인한 `PROGRESS/renewed`만 분자에 추가합니다. 미구성, 중복, 재등록, 자료 누락, 90초 초과 공백 또는 순서·관측이 불확실한 구간은 집계를 보류합니다. 14개 완전한 표본을 10초 간격으로 재생하면 기준값 1회와 갱신 13회로 표시되며 QMP 경과 130초, 정지 경과 0초가 유지됩니다.

## 생산자 보완과 회귀 시험

후속 hangctl 변경에서 매 이벤트마다 정기 실행 여부, 명령·검사 범위, 표본 ID, 전역 자동 복구·libvirtd 재시작 사용 여부, 보호 이벤트의 검증된 UUID와 세대, 비식별 워커 바인딩·공급자 표본 ID를 일관되게 내려주면 보수적 결합을 줄일 수 있습니다. 기존 배포본에서 정보가 없을 때는 불명으로 유지합니다.

`VmObservationCollectorTest`의 익명 JSONL 생성기로 최초 동기화, 관측 누락과 장치 변경, 중복·시간 역전·재기동, 확인 순번과 페이지 경계, 보호 및 워커 신호의 기대값을 검증합니다. 고정 경로를 사용하는 실제 래퍼와 달리 시험은 별도 파일·부팅 ID·가동 시간만 주입합니다.
