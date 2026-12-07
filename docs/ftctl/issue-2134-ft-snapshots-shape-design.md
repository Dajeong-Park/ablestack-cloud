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

# 장애 보호 VM의 스냅샷·형상 변경·보조 오퍼링 설계

[Cloud Epic #2134](https://github.com/ablecloud-team/ablestack-cloud/issues/2134)

## 검토 기준과 현행 처리

2026-12-07 기준 Cloud `ablestack-europa` `fc815f7d58378109e3a41196fdc7ffd3891129ca`와 QEMU Tools `main` `41e5711499627014eb38cd8030c78462a0f81ba0`의 소스를 확인했다. 실행 성공 여부와 복구 결과는 아래 인수 시험에서 검증한다.

| 요청 | 일반 UI·API와 실행 경로 | 현재 FT에서의 판정 |
| --- | --- | --- |
| 메모리 포함 VM 스냅샷 | `createVMSnapshot(snapshotmemory=true)`. 실행 중 KVM VM의 QCOW2 전략과 호스트의 libvirt 내부 메모리 스냅샷을 사용한다. vGPU, 암호화 루트, 백업/추적 및 스토리지 제약이 적용된다. | 일반 조건을 만족하면 요청 경로에 진입할 수 있다. 양측 COLO와 메모리·장치·디스크 시점이 조율된 FT 스냅샷 기능은 없다. |
| 메모리 미포함 VM 스냅샷 | `createVMSnapshot(snapshotmemory=false)`. Filesystem, NetworkFilesystem, SharedMountPoint는 조건 충족 시 파일 기반 디스크 스냅샷 전략을 사용한다. 다른 스토리지는 별도 전략과 설정을 사용한다. | 일반 전략이 현재 FT 쓰기 경로를 재구성하거나 기존 기반 경로를 처리할 수 있다. FT 보호 세대와 연결된 VM 단위 정합성이 확인되지 않으므로 지원으로 판정하지 않는다. |
| 볼륨 스냅샷 | 일반 `createSnapshot`과 정책 스케줄러가 연결된 볼륨의 VM으로 작업을 제출한다. KVM 파일 경로는 스냅샷·병합을 수행할 수 있고, RBD 경로는 기반 RBD 이미지에 스냅샷을 생성할 수 있다. | 일반 조건을 만족한 요청을 사전에 일관되게 차단하는 FT 규칙이 없다. 기반 이미지와 COLO 활성 오버레이가 달라 최근 쓰기를 놓치거나 계보가 변경될 수 있다. |
| 볼륨 및 CPU·메모리 변경 | `attachVolume`, `detachVolume` 및 `scaleVirtualMachine`/정지 VM 오퍼링 변경은 일반 작업이다. 게스트, 호스트, 오퍼링, 스토리지의 일반 제한을 적용한다. | 개별 VM의 장치·사양만 바뀔 수 있다. 보호 등록 시 작성한 디스크 맵이나 보조의 런타임 XML이 새 형상과 일치한다는 보장이 없다. |
| 양측 컴퓨트 오퍼링 | 원본은 기존 오퍼링을 사용한다. 보조는 `FTCTL Internal Custom Compute` 숨김 오퍼링으로 프로비저닝하며 원본의 유효 vCPU, CPU 속도, RAM을 복제한다. 등록·재배치에서 사용자가 별도 보조 오퍼링을 선택하는 입력은 없다. | 나중에 오퍼링 선택이 가능해져도 실제 게스트 하드웨어 규격은 원본과 일치해야 한다. COLO는 원본 libvirt XML을 바탕으로 보조를 시작한다. |

현재 `FtctlLifecyclePolicy`는 보호 레코드의 원본·보조를 식별하며 일반 시작·재기동·종료·이동과 호스트 유지보수를 제한한다. 스냅샷의 백업 추적 검사, KVM 작업 잠금, DR 볼륨 잠금은 각각의 경합과 데이터 경계를 검사하지만 이 FT 보호 상태에 맞춘 정책은 없다.

근거는 [FT 수명주기 정책](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/server/src/main/java/com/cloud/ftctl/FtctlLifecyclePolicy.java#L52), [VM 스냅샷 전략 선택](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/server/src/main/java/com/cloud/vm/snapshot/VMSnapshotManagerImpl.java#L398), [KVM 볼륨 스냅샷](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/KVMStorageProcessor.java#L2534), [보조 컴퓨트 사양](https://github.com/ablecloud-team/ablestack-cloud/blob/fc815f7d58378109e3a41196fdc7ffd3891129ca/plugins/integrations/ftctl-service/src/main/java/com/cloud/ftctl/FtctlProtectionProvisioningServiceImpl.java#L1239)에 있다.

## 1단계 — 일반 작업의 안전 차단과 표시

- 기존 `FtctlLifecyclePolicy`의 보호 쌍 판별을 재사용한다. 구성이 남아 있는 원본·보조와 보호 볼륨 매핑 전체를 검사한다. 보조가 활성화된 상태, 보조 유지보수, 재해석이 필요한 오류 상태에서도 일반 쓰기 차단을 적용한다.
- API 접수 전에 차단하고 비동기 실행 직전 다시 검사한다. 보호 등록과 일반 작업이 동시에 들어온 경우 원본 ID 기준으로 직렬화한다. 예약 작업은 차단 사유를 남기고 이번 실행을 건너뛴다. 기존 정책과 스냅샷 기록의 조회는 지원한다.
- 범위에는 VM 스냅샷 생성·복원과 실행 디스크 계보에 영향을 주는 삭제·병합, 직접·예약·스냅샷에서 파생한 볼륨 스냅샷과 복원, 연결·분리·크기 변경, 정지·실행 중 오퍼링 변경을 포함한다. 보호 볼륨은 VM에 붙어 있는지와 관계없이 기존 보호 맵으로 찾는다.
- VM 상세와 볼륨 탭, 스냅샷 목록, 연결 VM 선택 화면에 같은 차단 사유를 표시한다. UI 비활성화와 서버 거부는 같은 판정에서 나온다.
- 기존 스냅샷 계보와 진행 중인 스냅샷·변경 작업도 FT 등록 시 사전 확인한다. 해석할 수 없는 관계는 등록 전에 설명한다. 기존 스냅샷을 삭제하거나 태그를 지우는 조치로 통과시키지 않는다.

## 2단계 — 계획 작업과 Cloud·QEMU Tools 계약

| 단계 | Cloud | QEMU Tools |
| --- | --- | --- |
| 사전 검사 | 권한, 작업 ID, 보호 세대, 원본·보조·등록 볼륨, 스토리지 지원, 대상 용량, 예상 보호 공백과 중단을 확인 | 실제 활성 측, 펜싱, 두 도메인 및 쓰기 그래프와 블록 작업을 확인 |
| 계획 전환 | 원본이 권위 측인 보호 쌍에서 승인된 작업을 예약하고 동일 쌍의 경합 작업을 막음 | 기존 보조 유지보수·런타임 해제 동작으로 원본 디스크 정합성과 단독 실행을 확인하고 보조를 안전하게 비활성화 |
| 작업 | 서버가 작업 ID·보호 세대에 한정해 승인된 단독 실행 작업을 요청 | 실제 쓰기 볼륨과 승인한 장치·그래프가 일치하는 경우에만 작업. 완료 증거와 남은 작업을 반환 |
| 재보호 | 실제 결과를 재조회하고 Cloud 볼륨 맵·오퍼링을 새 정의와 대조. 양측 실제 미러링을 관찰한 뒤 완료 | 작업 뒤 원본 정의와 실제 쓰기 디스크를 다시 확인. 새 세대의 디스크 복제 및 동일한 게스트 형상으로 보조를 구성 |
| 실패·재시도 | 작업 결과와 보호 상태를 따로 저장. 결과가 불명확하면 상태 조회와 복구를 먼저 수행 | 활성 데이터의 소유권과 복구 사본을 유지. 이전 보호 세대의 보조를 현재 권위로 승격하지 않음 |

기존 보조 유지보수는 출발점이다. 스냅샷이나 장치 변경 이후에는 이전 해제 증명서와 디스크 맵을 재사용하지 않는다. 같은 작업 ID의 재시도는 이전 적용 결과를 조회하고 이어갈 수 있어야 한다. 원본의 권위가 확인된 경우에만 MVP 계획 작업을 지원한다. 펜싱 확정 전, 승격 중, 복귀 중에는 별도 작업을 대기시키거나 차단한다. 보호 공백과 서비스 중단 예상은 승인 화면 및 이벤트에 표시한다.

## 3단계 — 디스크 스냅샷과 복원

- 볼륨 스냅샷은 단독 실행이 확인된 원본의 실제 쓰기 노드를 기준으로 생성한다. Local·GFS2의 파일/오버레이와 RBD의 기반 이미지·활성 오버레이를 각각 검증한 뒤 조합별로 허용한다. 보조 기반 디스크, COLO 임시 오버레이 또는 현재 쓰기가 반영되지 않은 RBD 이미지에서 성공으로 처리하지 않는다.
- VM 디스크 스냅샷은 루트와 모든 쓰기 가능 볼륨의 같은 시점을 저장한다. 필요한 EFI 상태는 플랫폼이 지원하는 형식의 NVRAM과 함께 검증한다. 단일 볼륨 스냅샷에 VM 전체 또는 MySQL 트랜잭션 정합성을 표시하지 않는다.
- 필요한 경우 게스트를 동결하고 모든 종료 경로에서 해동한다. 한 볼륨이라도 실패하면 부분 결과를 복구 가능 상태로 공개하지 않는다. 스냅샷은 FT 보호 세대의 임시 파일과 독립된 복구 사본으로 보존한다.
- 먼저 격리된 새 VM 또는 새 볼륨으로 복원하고 부팅/데이터를 검증한다. 기존 VM에 덮어쓰는 복원은 별도 계획 작업으로 승인받아 단일 권위와 재보호를 확인한다.
- 메모리 포함 VM 스냅샷은 디스크 경로 뒤에 평가한다. 단독 실행의 RAM과 디바이스 상태, 디스크, UEFI 가변 상태를 같은 시점에 포획하고 복구 복제본에서 실제로 복원한 조합만 공개한다. 재보호와 복제본 기동 이후에도 독립 사본이 유지되어야 한다. 공통 스냅샷 옵션을 통해 활성 COLO 쌍에 직접 적용하는 경로는 차단한다.

## 4단계 — 볼륨·CPU·메모리 및 보조 오퍼링

- 볼륨 연결·분리는 권위 원본에서 한 번 수행한다. 볼륨 UUID, 포맷, 크기, 컨트롤러 및 슬롯, 데이터 경로를 새로 확인하고 보조 자원과 보호 맵을 다시 만든다. 지원되는 단독 VM·볼륨 조합에서 연결 작업 중 서비스 유지 여부를 시험한다.
- CPU 및 RAM 변경은 양쪽의 용량 예약과 새 사양의 호환성 확인 후 수행한다. 재기동이 필요한 변경은 계획 작업으로 표시한다. 원본과 보조가 동일한 유효 vCPU 및 RAM으로 다시 미러링할 때만 완료로 보고한다. 런타임 두 곳에 일반 핫플러그 명령을 독립적으로 보내지 않는다.
- 보조 오퍼링은 기존 숨김 가변 오퍼링을 기본값으로 사용한다. 신규 선택지는 보조 호스트의 배치·자원 예약을 검증하고, 원본과 동일한 유효 게스트 형상인 경우에만 제공한다. vCPU 최대값과 토폴로지, 현재 및 최대 RAM, CPU 모델과 기능, NUMA, 기종·UEFI·장치 주소가 일치해야 한다.
- 오퍼링 이름·ID나 호스트 측 예약·배치 정책의 차이는 게스트에 보이는 규격을 바꾸지 않는 범위에서 허용 후보로 삼는다. 호스트 QoS 적용은 Cloud 표시값, 생성 XML, 실제 제한 값과 서비스 측정을 대조해 지원 결정을 한다. CPU·RAM이 다른 보조 오퍼링 선택은 거부한다.
- 기존 등록은 기본값으로 해석한다. 재배치, 페일백, 보조 재생성에서 선택 오퍼링을 보존하고 부팅 규격 및 양쪽 호스트의 용량을 다시 검증한다. 불일치는 UI에 구체적인 항목을 표시한다.

## 검증 계획과 완료 판정

| 영역 | 필수 검증 |
| --- | --- |
| 보호 및 경합 | 실제 Mold UI, 직접 API, 예약 정책, 관리·일반 사용자. 원본·보조, 승격 후 보조 활성, 유지보수, 실패 복구 상태에서 차단·안내·작업 시작 전 검사 일치 |
| 스토리지 | Local↔Local, Local↔GFS2, GFS2↔GFS2, GFS2↔RBD, RBD↔RBD 중 각 작업의 지원 조합에서 생성 후 복원과 재보호. 미지원 조합은 쓰기 작업 전 거부 |
| OS와 부하 | Ubuntu, Rocky, Windows BIOS·EFI Non Secure Boot의 지원 교차점, 일반 파일시스템과 MySQL. 제출부터 재보호 완료까지 서비스 영향과 승인된 쓰기의 누락·중복을 대조 |
| 실패·복구 | 다중 디스크 중간 실패, 작업 재시도, 관리 서버·에이전트 재시작, 호스트 장애와 펜싱 경합, 원본의 권위 보존. 기존 스냅샷·백업 및 DR 경로 회귀 검증 |
| 형상·오퍼링 | 동일 vCPU·RAM의 다른 오퍼링과 자원 정책 검증, 비호환 CPU/메모리·호스트 용량 부족 거부, 양쪽 libvirt/QMP와 Mold 표시 일치, 페일오버·페일백·재생성 이후 일치 |

후속 구현은 안전 차단과 런타임 계약을 먼저 적용한다. 디스크 스냅샷과 형상 변경·오퍼링 작업은 계약 검증이 끝난 경로부터 진행하고, 메모리 스냅샷은 독립 복구 사본의 기동 및 상태 검증 이후 허용 범위를 결정한다.

## 공통 계획 작업과 복구

Mold 장애 보호 탭의 계획 디스크 스냅샷에서 VM 이름, 보호 공백과 디스크 복사 범위를 확인한 뒤 승인한다. Mold는 작업 UUID와 승인 시점의 보호 세대, 원본·보조 UUID, 두 호스트의 UUID를 저장한다. 예상 세대와 현재 상태가 일치하는 보호 쌍만 승인할 수 있다.

관리 서버는 기존 미러링 검증, 보조 유지보수와 단독 원본 확인, 디스크 사본 생성, 재보호, 새 세대 검증 순으로 진행한다. 각 확인을 마친 단계는 VM의 숨김 작업 정보에 저장한다. 다시 시작한 관리 서버에서도 같은 작업 ID의 마지막 단계와 실패 사유를 조회할 수 있다. 실행 중 서로 다른 작업 ID의 요청과 기존 보호 전환은 거부한다.

작업 결과와 장애 보호 상태는 각각 조회한다. 디스크 사본을 생성한 뒤 새 세대와 양쪽 디스크 그래프를 확인할 때 작업을 완료한다. FT 복구 사본의 목록 등록, 개별 볼륨 선택과 격리 복구는 Cloud #2138에서 연결한다.
