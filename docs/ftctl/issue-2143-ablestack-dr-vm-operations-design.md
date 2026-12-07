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

# ABLESTACK 양방향 DR 보호 VM 운영 계약

[Cloud Epic #2143](https://github.com/ablecloud-team/ablestack-cloud/issues/2143) · 기준 코드 `fc815f7d583` · 2026-12-07

## 코드에서 확인한 현재 동작

| 영역 | 확인 결과 |
| --- | --- |
| 원본 라이브 마이그레이션 | 일반 호스트 이동과 스토리지 동반 이동은 VM 작업 큐에서 각각 검사한다. VM 정책은 원본 관계를 조회하지 않으므로 원본의 호스트만 이동하는 경로에는 일반 KVM·스토리지 조건이 적용된다. 스토리지 동반 이동 및 개별 볼륨 이동에는 보호 볼륨 가드가 추가로 적용된다. 원본 브로커는 현재 VM 호스트를 우선 후보로 삼지만 진행 중인 작업은 기존 런타임 소유자를 별도로 고려한다. |
| VM 디스크+메모리 스냅샷 | Cloud의 기본 KVM 전략은 실행 중인 VM과 QCOW2 볼륨을 요구한다. 암호화 루트나 vGPU 등의 제한도 적용된다. 일반 VM 스냅샷 경로에는 DR VM 역할 가드가 없으며 KVM의 호스트 잠금은 DR 쓰기 권한과 같은 계약을 제공하지 않는다. RBD RAW 원본에 기본 메모리 스냅샷 지원을 전제할 수 없다. |
| VM 디스크 스냅샷과 볼륨 스냅샷 | VM 디스크형은 VM 상태, 스토리지별 전략과 설정에 의존한다. VM 디스크형 내부에서 볼륨 스냅샷 경로를 사용하면 보호 볼륨 가드가 적용될 수 있다. 일반 볼륨 스냅샷 생성 및 되돌리기는 원본·대상 보호 볼륨에서 차단된다. RBD의 DR 스냅샷은 FTCTL이 이름과 기준점으로 관리하고 qcow2 복구 지점은 비트맵과 불변 체크포인트로 관리한다. 분리된 경로만으로 사용자 작업과의 동시 실행 안전성을 보장할 수 없다. |
| CPU·메모리·디스크 | 원본 오퍼링 변경은 DR 정책이 일괄 차단하지 않는다. 보호 대상의 수동 오퍼링 변경과 양측 보호 볼륨의 연결·분리·확장·이동·루트 교체는 차단된다. #955의 실행별 컴퓨트 설정은 DR 내부 권한을 사용한다. |
| 시작·정지·재부팅·파기 | 원본은 일반 VM 입구의 역할 판단에 포함되지 않는다. 하위 볼륨 정리 또는 다른 호스트 정책이 이어질 수 있으므로 실제 파기의 성공을 뜻하지 않는다. 대기·시험 대상은 관련 일반 VM 작업이 차단된다. TARGET 권한의 운영 대상은 활성 Run이 없으면 시작·정지·재부팅만 일반 작업으로 허용된다. |

[VM 권한 정책](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/plugins/integrations/disaster-recovery/src/main/java/com/cloud/dr/DrVmOperationPolicy.java#L79-L112) · [볼륨 보호 원본 조회](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/plugins/integrations/disaster-recovery/src/main/java/com/cloud/dr/DrVolumeOperationPolicy.java#L168-L205) · [VM 작업 큐 매핑](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/engine/orchestration/src/main/java/com/cloud/vm/VmWorkJobDispatcher.java#L40-L60) · [VM 스냅샷 전략 선택](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/server/src/main/java/com/cloud/vm/snapshot/VMSnapshotManagerImpl.java#L441-L493) · [원본 Agent 라우팅](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/plugins/integrations/ftctl-service/src/main/java/com/cloud/ftctl/FtctlDrSiteAgentBrokerServiceImpl.java#L460-L499)

## 제안하는 정책

| 관계와 상태 | 전원 | 호스트 이동 | 스냅샷 | 사양 변경·파기 |
| --- | --- | --- | --- | --- |
| 원본이 쓰기 권한을 가진 안정 상태 | 일반 시작·정지·재부팅. 정지는 기존 오프라인 복제 가능 경로를 유지 | 동일 공유 스토리지에서 디스크를 옮기지 않는 이동만 조건부 허용 | 저장소별로 검증한 종류의 생성·삭제만 허용. 보호 중 되돌리기 차단 | 디스크 변경 없는 CPU·메모리부터 조건부 허용. 파기·영구삭제·재설치 차단 |
| 대상이 쓰기 권한을 가진 안정 상태 | 기존 시작·정지·재부팅 허용 규칙 보존. 역복제나 페일백 경합 시 실행 보류 | 초기 단계에서는 현행 차단 유지. 후속 검증 시 대상 역할에 대해 별도 허용 조건 설정 | 초기 단계에서는 현행 일반 작업 허용 범위를 확대하지 않음 | CPU·메모리는 페일백 계약 검증 후 별도 허용. 보호 볼륨 변경과 파기 차단 |
| 보호 대기·격리 시험·권한 전환·권한 불명 | 현재 단계가 소유한 DR 실행에 필요한 동작만 허용. 쓰기 권한이 없는 측의 일반 기동 차단 | 차단 | 차단 | 차단 |
| 보호 해제 및 자원 소유권 정리 완료 | 일반 정책 | 일반 정책 | 일반 정책 | 일반 정책 |

### P1 권한과 수명주기

- 기존 `DrVmOperationPolicy`, `DrVolumeOperationPolicy`, `DrVmOperationLocks`와 VM/API 제한 응답을 확장한다. 로컬 원본 Plan과 원격 원본의 영속 보호 기록을 같은 기준으로 조회한다. 현재 `held/released` 표시는 보호 관계를 찾는 근거로 사용하고, 전원·데이터 변경에 필요한 권한 증거에는 Plan UUID, VM UUID, 권한 측, 세대 및 확정 상태가 포함되어야 한다. 여러 보호 관계 중 하나라도 작업을 거절하면 실행을 보류한다.
- 운영 권한 전환 전에 신뢰할 수 있는 격리 증거를 확보한다. 원본 관리 서버의 연결이 끊겨도 기존 재해 페일오버의 격리·복구 지점 계약으로 대상에서 복구할 수 있어야 한다. 원본 재접속 후 오래된 권한과 지연된 작업으로 다시 기동되지 않는지 확인한다. `PAUSED`는 복제를 일시중지한 상태이며 보호 해제의 근거로 사용하지 않는다.
- API 접수와 실제 실행 직전 모두 재평가한다. 백그라운드 HA 재기동, 유지보수 이동, 비동기 재시도, 관리 서버 재시작에서도 같은 판정을 적용한다. 내부 예외는 기존 Plan·Run·VM·Operation과 최신 권한 세대에 묶는다. 충돌 오류와 작업 가능 상태를 VM 상세 및 작업 메뉴에 표시한다.

#### Cloud #2145의 양 사이트 권한 확인

- 원격 원본의 기존 보호 표시는 계획과 VM 관계를 확인하는 데 사용한다. 원본 Mold는 등록된 Mold 관리 사이트와 기존 사이트 자격증명을 사용하여 계획을 관리하는 Mold의 현재 권한을 조회한다. VM 세부 정보에는 관리 사이트의 주소만 기록한다. 일반 전원 작업에서는 재사용 가능한 권한 토큰을 보관하지 않는다.
- 관리 사이트는 Plan과 원본 VM UUID, 현재 쓰기 권한 측, 권한 세대와 활성 Run을 알려 준다. 원본 Cloud는 관리 사이트를 조회할 수 없거나 보호 계획·세대가 확인되지 않으면 일반 전원 작업을 보류한다. 시작·정지 등 실제 VM 작업을 큐에서 실행할 때도 다시 조회한다.
- 계획된 페일오버와 페일백의 내부 전원 작업에는 같은 Plan과 VM의 진행 중인 Run과 허용된 전원 작업을 사용한다. 일반 사용자 작업에는 이 예외를 적용하지 않는다. 재해 페일오버는 기존 원본 격리 절차를 사용하며, 복구된 원본이 전원 작업을 실행할 때 최신 권한을 다시 확인한다.
- 기존 사이트를 갱신할 때는 두 Mold에 상대 사이트를 등록하고, 관리 사이트를 조회할 수 있는 기존 Mold API 자격증명을 확인한다. 연결이 완료되기 전이나 관리 사이트에 연결할 수 없는 동안에는 원격 원본의 일반 전원 작업이 보류된다. 보호 해제 뒤에는 일반 정책을 적용한다.

#### QEMU Tools #139의 쓰기 권한 재검증

- 호스트는 기존 Plan·VM 바인딩과 활성 전환 세션, Cloud가 기록한 권한 측과 세대, 워커 소유권을 복제 주기 시작 시 확인한다. 실행 도중 하나라도 바뀌면 이전 워커가 복구 지점과 최신 READY 상태를 갱신할 수 없다.
- 대상 사이트의 복구 가능 여부는 기존 격리 및 영속 복구 지점 계약으로 판단한다. 원본이 다시 접속할 때 Cloud는 전원 작업 권한을 조회하고, FTCTL은 호스트에서 확인한 현재 소유권으로 쓰기와 지점 게시를 재검증한다. 배포 시 장기 실행 워커가 읽은 코드의 SHA를 설치된 스크립트와 대조한다.

### P1 호스트 이동과 동기화 인계

- 호스트 이동과 스토리지 이동의 의도를 구분한다. 디스크 식별자, 풀과 용량의 동일성을 확인한 호스트 이동만 초기 허용 범위에 둔다. 이동 권한을 평가할 때 기존 QMP 블록 작업과 최종 동기화·권한 전환이 진행 중이면 실제 작업 종료까지 대기 또는 재시도 사유를 반환한다.
- VM·볼륨 잠금은 기존 정렬 순서를 사용한다. 사이트 간 호출이 이어지는 작업에서는 원격 응답을 기다리는 동안 로컬 DB 잠금이 교착하지 않도록 영속 작업 상태와 세대 확인을 사용한다. 새 VM 호스트를 실행 시점에 다시 찾고, 복제 워커 권한은 현재 VM 호스트와 별도로 검증한다. 체크포인트 완료 및 커서 갱신은 같은 세대의 증거로만 확정한다.

#### QEMU Tools #140의 호스트 확인 계약

Mold는 현재 VM 호스트와 활성 복제 워커를 따로 확인합니다. 일시중지가 완료되면 기존 워커에서 제어 세대와 READY 지점을 확인하고, 원본 VM 호스트에서 전체 디스크와 기준점 증거를 읽습니다. 이동한 호스트에서 같은 디스크와 기준점을 확인한 다음 기존 워커를 종료하도록 요청합니다. 새 워커는 확인된 RBD 스냅샷을 사용하거나 GFS2/qcow2의 영속 비트맵을 사용합니다.

QMP 작업 경합이나 작업 중 소유권 변경을 감지하면 기존 복구 지점을 보존합니다. 동일 저장소와 데이터의 연속성을 확인하지 못하면 이동 후 복제 재개를 보류하고 재시드 사유를 제공합니다. 정상 인계에서는 기존 READY 지점과 권한 세대를 기초로 새 워커를 복구합니다.

#### Cloud #2146의 일반 VM 이동과 복구 실행

- API 접수와 VM 작업 실행 시 원본 쓰기 권한과 공유 스토리지 조건을 확인합니다. 일반 라이브 이동과 유지보수 이동이 같은 호스트 이동 경로를 사용합니다. 현재 공유 풀을 양쪽 호스트에서 사용할 수 있는 RBD와 GFS2 디스크를 대상으로 합니다. 스토리지 동반 이동과 보호 디스크 이동은 제한합니다.
- 계획을 관리하는 Mold가 인계용 복구 실행을 예약합니다. 원본 Mold는 현재 VM 호스트와 기존 복제 워커를 구분해 이전 READY 지점으로 일시중지를 확인하고, 이동 전후에 같은 디스크와 기준점인지 검사합니다. 새 호스트가 확인되면 이전 워커를 종료하고 확인된 지점을 기준으로 해당 호스트에 복구 실행을 보냅니다.
- 이동 전에 실패하면 해당 요청이 설정한 일시중지만 해제합니다. 이동 후 기준점을 확인할 수 없으면 마지막 READY 지점을 보존하고 오류 사유를 복구 실행에 기록합니다. 동일 VM의 복수 보호 관계는 한 번의 인계로 안전하게 처리할 수 있을 때까지 이동을 보류합니다.
- 보호 원본의 Mold 이동 화면은 같은 스토리지로 이동할 수 있는 호스트를 표시합니다. 생성된 ConfigDrive의 트레이가 잠긴 경우 같은 ISO를 다시 연결하는 처리를 적용합니다.

### P2 사용자 스냅샷

- `createVMSnapshot`의 디스크형·디스크+메모리형과 `createSnapshot`의 볼륨형을 구분한다. 생성·삭제·되돌리기 및 예약 스냅샷에 같은 정책을 적용한다. 기존 스냅샷 API와 UI의 일반 유형·수명주기를 유지하고 DR 지점은 해당 Plan의 복구 지점에서 조회·삭제한다.
- RBD 일반 볼륨 스냅샷은 DR 기준 스냅샷과 명시적 소유·참조를 분리할 수 있는지부터 검증한다. qcow2의 디스크형·메모리형은 내부/외부 체인, 활성 블록 노드, 영속 비트맵과 복구 이력의 상호 영향을 검증한 뒤 조합별로 허용한다. DR이 사용하는 스냅샷을 이름만으로 분류하거나 일반 삭제·되돌리기에 노출하지 않는다. 사용자 스냅샷은 DR 보존 정책에 의해 삭제되지 않아야 한다.

### P2 사양 변경

- CPU·메모리 오퍼링과 hot/cold 변경을 각각 평가한다. 수동 변경은 디스크 재배치 없이 현재 운영 VM만 변경하고 권한 전환에서 사용한 실행별 사양과 별개로 기록한다. 다음 페일오버·페일백에서 적용되는 원본 사양, 계획 기본값 및 명시적인 실행 오퍼링을 API와 UI에 표시한다.
- 디스크 증설·추가는 보호 매핑과 세대 변경 절차를 갖춘 뒤 지원을 검토한다. 새 매핑의 전체 검증 전에는 기존 READY 지점을 보존한다. 디스크 축소·제거·루트 교체의 일반 작업은 보호 해제 뒤 허용한다.

## 수용 검증

- 31 GFS2/qcow2→32 RBD와 32 RBD→31 GFS2/qcow2에 시험용 원본 VM과 다중 디스크를 구성한다. 원본 라이브 이동 전후 같은 데이터와 다음 지점이 확인돼야 한다. 복제·스냅샷·이동 경합 및 Agent 재시작에서도 이전 READY 지점과 권한을 보존한다.
- 정상, PAUSED, 동기화 중, 전환 중, 운영 대상, 역복제, 페일백 완료, 해제, 원본 사이트 단절과 복귀에 대해 VM·볼륨·스냅샷 API 및 UI를 대조한다. 제한 작업 실행 시 부수적인 상태 변경이 없어야 한다. 원본과 대상이 동시에 쓰기 가능하지 않아야 한다.
- 스토리지별 사용자 스냅샷 생성·삭제와 DR 지점 보존을 확인한다. CPU·메모리 변경 및 페일오버 실행별 오퍼링이 상대편 사양을 덮어쓰지 않음을 확인한다. VMware→RBD와 Nutanix, 기존 release tombstone, 중지 원본과 원본 단절 복구를 회귀 검증한다.
- 이번 조사는 Upstream 코드와 31·32 Mold의 HTTP 응답을 확인했다. 위 표의 실 VM 작업과 스토리지별 병행 동작은 이 Epic의 인수 검증으로 남겨 둔다.
