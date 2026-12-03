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

# 기존 VM 작업, 이벤트 진행·중단, QCOW2·RBD 양방향 변환

[Epic #2080](https://github.com/ablecloud-team/ablestack-cloud/issues/2080) · [Draft PR #2081](https://github.com/ablecloud-team/ablestack-cloud/pull/2081) · 제품 소스 `41fe8b19a57`

## 기존 복제·마이그레이션의 개선 범위

이전 구현 계획은 많은 기존 경로를 회귀 확인에 포함했다. 기존 작업도 UI·API 흐름, 상태와 오류 안내, 재시도 및 작업 추적을 개선 대상으로 삼는다.

| 기존 작업 | 소스에서 확인한 경로 | 개선 및 완료 기준 |
| --- | --- | --- |
| 동일 풀 VM 복제 | `cloneVirtualMachine` 기본 Full/명시적 Linked, 원본 배치·계정 보존, 다건 배치와 실패 항목 재시도 | 기존 대상 생략 요청과 Full/Linked 동작을 유지하고 배치 결과·원본/대상·backing 관계를 표시한다. RAW full의 Linked 차단, 시작 여부, 재시도에 따른 완료 결과와 실제 기동을 대조한다. |
| GFS2 빠른 복제 | 동일 SharedMountPoint의 QCOW2 fast clone과 후속 flatten, 정지 원본의 검증된 명시적 RAW 복사, VM 화면의 flatten 진행·대역폭 제어. 전원 조작에서 서버가 flatten 중단·재개를 조정한다. | 원본 및 복제본의 상태와 현재 처리 디스크를 표시한다. 별도 일시 정지·재개 제어는 안전한 호스트 경로를 검증한 뒤 제공하고, 작업 중단과 구별한다. 참조 중인 부모·완료 복제본을 유지한다. |
| 실행 중 호스트만 이동 | `migrateVirtualMachine(hostid)`의 수동/자동 후보 선택 및 공유 풀 유지 | 호스트 필수 조건과 유지할 풀·볼륨을 검토 단계에 표시한다. 호스트만 바뀌고 볼륨이 같은 풀을 유지하는 것을 검증한다. |
| 기존 호스트+스토리지 라이브 이동 | `migrateVirtualMachineWithVolume`의 자동 배치와 단일/볼륨별 대상 매핑 | 현재 지원 경로도 사전 검증, 진행/복구 흐름의 개선 대상으로 다룬다. 기존 로컬·공유 조합, 실제 대상 XML, 네트워크/I/O 연속성을 대조한다. |
| 정지 VM 스토리지 이동 | `MigrateVMStorage`가 단일 풀 또는 볼륨별 매핑을 `vmStorageMigration`에 전달 | 대상 매핑·호스트 접근성과 차단 이유를 표시한다. 전원 상태, 다음 부팅, 볼륨 식별자·장치 순서·데이터를 검증한다. |

공통 UI를 쓰는 API·권한 역할·하이퍼바이저 경로도 기존 동작을 점검하고 조사 결과와 수정 내역을 남긴다. KVM Local/GFS2/RBD에 대한 신규 조합 활성화는 해당 풀·Agent 검증을 따른다. VM 보호, 백업, 스냅샷, 동시 작업과 기존 권한 검사를 유지한다.

[복제 배치·재시도 UI](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/CloneVM.vue#L276-L341) · [flatten 상태 UI](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/widgets/CloneFlattenControl.vue#L21-L87) · [실행 중 이동 요청](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/MigrateWizard.vue#L327-L379) · [정지 VM 이동 화면](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/MigrateVMStorage.vue#L139-L172) · [정지 VM 스토리지 이동](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L8252-L8311)

## 기존 이벤트 메뉴와 화면 하단 패널에서 진행도 확인 및 작업 중단

### 현행과 제안

- 복제는 `queryVMCloneBatch`로 단계·대상별 결과를 조회하고 일부 GFS2 경로가 별도로 flatten 진행률을 노출한다. 이동 마법사는 비동기 Job 결과를 폴링한다. KVM의 timeout/disconnect 처리에는 abort 사용점이 있지만 사용자가 정확한 복제/이동 작업을 이벤트에서 안전하게 중단하는 계약은 확인되지 않았다.
- **이벤트 메뉴** `event.js`의 기존 목록에 관련 시작 이벤트의 단계·확인 가능한 진행도만 표시한다. 이벤트를 열면 `DetailsTab`의 상세 필드 아래에서 연결 작업의 최신 상태와 중단을 확인한다. 기존 이벤트 타임라인은 기록과 연결 작업을 같은 이벤트 안에서 확인하는 데 사용한다. VM 상세의 이벤트 탭에서는 해당 기존 이벤트 상세로 연결한다.
- **화면 하단 최근 이벤트/경보** `GlobalLayout`에 배치된 기존 `EventSidebar`를 확장한다. 헤더 알림의 기존 메뉴에서 열고, 하단의 `최근 이벤트`·`경보` 탭, 접기·닫기·높이 조절을 유지한다. 해당 행을 선택하면 같은 패널의 목록 아래에 진행 정보와 중단 동작이 펼쳐진다. 경보 탭은 실제 경보에 연결된 작업만 표시한다.
- `EventSidebar`가 현재 `listEvents`의 최근 20건을 `event.recent.minutes`로 필터링하는 동작을 유지한다. 권한 내 진행 중·복구 확인 중 작업은 시간 창과 별도로 조회해 시작 이벤트 ID로 결합하고, 같은 행을 중복 표시하지 않는다. 작업이 끝나면 기존 시간 창으로 복귀한다. 패널 접기·닫기는 패널의 갱신만 제어한다.
- 기존 이벤트 기록을 감사에 사용한다. 서버의 작업/시도 UUID와 Job 및 이벤트 추적 ID를 연결해 최근 상태, 진행의 출처, 업데이트 시각, 사용자 권한별 중단 가능 여부를 조회한다. 이벤트를 매 폴링마다 만들지 않는다. 조회할 수 없는 시작 시각/분모/진행률은 단계와 `진행률 미제공` 또는 마지막 수치의 시각으로 표시한다. 디스크 바이트와 배치 완료 수는 범위를 구분한다. 진행도와 상태는 새로고침·브라우저 재접속과 Job/Agent 재기동 후에도 같은 작업 식별자로 찾아간다.
- 작업 상세에는 단계, 최근 확인, VM/대상별 결과, 작업 중단 가능 이유를 표시한다. 현재 진행 중이거나 결과가 불확실한 기존 작업도 추적한다. 지표를 제공하지 않는 실행 경로는 단계·최근 확인을 먼저 노출하고, 정량 지표와 중단은 검증 후 활성화한다.

[화면 하단 EventSidebar](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/view/EventSidebar.vue#L39-L103) · [GlobalLayout의 하단 배치](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/page/GlobalLayout.vue#L135-L156) · [헤더 알림의 기존 열기 동작](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/header/HeaderNotice.vue#L68-L75) · [이벤트 메뉴·기존 상세와 타임라인](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/config/section/event.js#L24-L51) · [리소스·타임라인 조회](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/view/EventsTab.vue#L114-L138) · [KVM timeout과 중단](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/wrapper/LibvirtMigrateCommandWrapper.java#L286-L310)

### 중단 동작

| 단계 | 복제 | 마이그레이션 |
| --- | --- | --- |
| 대기·대상 준비 | 정확한 시도를 중단하고 새 복제본의 생성 의도 및 작업 소유 준비 자원을 확인한다. | 실행/정지 원본의 상태를 유지하고 대상 준비 자원을 확인한다. |
| 디스크 복사·라이브 전송 | 안전한 호스트 복사 중단을 지원하는 조합에서 사용한다. 다건 중 이미 완료된 VM·볼륨과 backing 의존은 유지한다. | 전환 전이고 소스가 계속 권위를 갖는 검증된 조합에서만 중단 요청을 받는다. |
| 확정·전환·응답 유실 | 생성 완료·활성 backing 관계 또는 불확실한 작업은 정리를 보류한다. | 전환 뒤에는 중단을 비활성화한다. 원본과 대상의 단일 실행/실물·DB 일치 확인을 우선한다. |
| 중단 요청 처리 | `중단 요청됨`과 `중단 완료`를 구분한다. 미완료와 정리대기·오류를 대상별로 표시한다. | 실제 호스트 중단과 원본 권위, 대상 정리 결과를 대조한 뒤 중단을 확정한다. 완료/전환이 먼저 끝나면 실제 결과를 표시한다. |

- 실행 작업 스코프의 권한과 최신 상태를 서버에서 재검증한다. 중복 클릭·응답 유실·Agent/관리 서버 재시작에도 같은 시도에만 적용하고 현재 실행의 보호·백업·스토리지 잠금과 작업 소유권을 확인한다. 일반 이벤트 삭제/보관과 작업 중단은 독립 동작이다.
- UI 닫기·폴링 중지는 실제 작업 상태를 바꾸지 않는다. 중단 가능한 단계에는 확인 화면에서 영향 범위를 표시한다. 큐에서 취소 가능한 경로를 먼저 연결하고, 실행 단계는 검증된 adapter와 결과 처리 구간을 명시한다. GFS2 flatten은 기존 전원 조작과 대역폭 제어를 보존하고, 검증된 일시 정지·재개를 별도 동작으로 제공한다.
- 실환경에서는 대기/준비/디스크 전송 중단, 완료와 요청 경합, 권한 부족, 재접속, 조회 타임아웃/중단 응답 유실, 다건 부분 성공, 전환 직후 요청을 각각 검증한다. 작업 항목의 최신 상태와 VM/볼륨의 전원·UUID·풀·데이터를 대조한다.

## QCOW2 ↔ RBD RAW 양방향 변환

### 기술적 근거와 현재 제한

- QEMU와 Ceph는 QCOW2 파일의 게스트가 읽는 데이터를 RBD RAW 이미지로 변환할 수 있다. Mold의 `LibvirtStorageAdaptor.copyPhysicalDisk()`에도 파일→RBD 변환과 RBD 원본→파일 변환 분기가 있다. `RbdVolumeAllocation`은 QCOW2 파일을 읽어 RAW RBD 대상으로 변환하고 크기·부모 관계·데이터를 검증한다. 이 파일 단위 경로를 재사용해 **정지 VM의 독립 Full 복제 및 스토리지 이동**을 양방향으로 연결할 수 있다. 기존 VM 복제의 명시적 정책 경로는 원본 풀과 정책을 요구하고, GFS2의 명시적 파일 어댑터도 RBD URI를 읽는 진입이 필요하다. [Ceph QEMU·RBD](https://docs.ceph.com/en/latest/rbd/qemu-rbd/#running-qemu-with-rbd) · [QEMU 이미지 변환](https://www.qemu.org/docs/master/tools/qemu-img.html)
- 비공유 스토리지 라이브 전송은 목적지 형식·크기로 준비한 이미지와 대상 XML을 사용할 수 있다. libvirt 블록 복사는 대상 XML에 형식과 장치를 지정해 게스트가 읽는 데이터를 옮기며, 동기화 후 전환 또는 원본 복귀가 가능하다. 이 기능은 양방향 라이브 변환의 기술적 후보이다. 제품의 현재 `MigrateDiskInfo`는 FILE/BLOCK·FILE/DEV 중심이고 기본 KVM 전략의 QCOW2 고정, 대상 RBD 네트워크 디스크·인증 구성 및 반대 방향의 파일 XML 반영이 추가 검증 대상이다. 런타임 버전, 전송 방식 및 장애 복구가 통과한 방향부터 공개한다. [libvirt 비공유 스토리지 이동](https://www.libvirt.org/migration.html#migration-of-vms-using-non-shared-images-for-disks) · [libvirt 블록 복사](https://libvirt.org/html/libvirt-libvirt-domain.html#virDomainBlockCopy)

[기존 파일→RBD 변환](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/LibvirtStorageAdaptor.java#L1841-L1866) · [RBD 원본 복사](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/LibvirtStorageAdaptor.java#L1888-L1907) · [QCOW2 원본 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/RbdVolumeAllocation.java#L367-L386) · [현재 이동 디스크 정보](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/core/src/main/java/com/cloud/agent/api/MigrateCommand.java#L171-L207)

### 단계별 범위

| 작업 | QCOW2 파일 → RBD RAW | RBD RAW → QCOW2 파일 |
| --- | --- | --- |
| 정지 VM의 독립 Full 복제 · 스토리지 이동 | Local 또는 GFS2의 검증된 QCOW2 `metadata` → RBD RAW `off` | RBD RAW `off` → 후보 Local 또는 GFS2 QCOW2 `metadata` |
| 실행 중 원본 Full 복제 | VM을 같은 시점에 고정할 수 있는 작업 소유 스냅샷·이미지부터 적용 | 검증된 불변 RBD 스냅샷과 대상 파일 풀에 접근할 수 있는 조합부터 적용 |
| 실행 중 VM·스토리지 이동 | 목적지 RAW 이미지 사전 준비, source/dest 도메인과 디스크 권위 검증 | 대상 QCOW2 사전 준비, RBD 네트워크 소스에서 파일 대상으로의 게스트 쓰기·경로 전환 검증 |
| 추가 정책 | `falloc`·`full`, 스냅샷·백업 추적 보존을 필요로 하는 경로는 조합별 검증 | 두 방향 모두 물리 할당 의미가 달라지는 정책의 암묵적 전환을 막고, 대상 `full`은 실제 할당 증거 확인 후 추가 |

- 사용자가 ROOT/DATA별 원본·대상 풀, 호스트, 형식과 대상 디스크 오퍼링·할당 정책을 확인하고 변환을 명시적으로 선택한다. 독립 Full 복제의 “Full”과 공간 할당 `full`을 구분한다. `metadata↔off`는 별도의 대상 계약 선택이며 원본과 물리 할당이 동등하다는 의미로 표시하지 않는다. 원본 계약과 새 대상 증거를 각각 이력에 기록한다.
- 원본 파일은 읽기 가능하고 안정된 상태를 확인한다. 복제 시 새 UUID, 이동 시 기존 공개 UUID와 장치 순서를 유지한다. 게스트 논리 바이트, 논리 크기, 새 이미지 형식·실제 할당·기동 및 재시작을 양방향으로 검증한다. 암호화·활성 스냅샷이나 dirty bitmap·보호 작업이 있으면 해당 조합의 보존 경로를 검증할 때까지 정확한 차단 사유를 표시한다.
- 라이브는 실행 중 원본 파일에 오프라인 변환을 적용하지 않고 libvirt가 지원하는 비공유 전송/블록 작업 경로를 검증한다. 양쪽 풀에 접근 가능한 조합의 사전 미러링은 직접 전송과 별도로 검증하며, 다른 호스트의 로컬 대상을 공유로 간주하지 않는다. 대상 전환 전에 게스트 쓰기 동기화, 전환 후 결과 확인과 불확실 상태 복구를 거쳐야 한다. 같은 호스트 다중 디스크 전환은 별도 타당성 이슈를 따른다.
- 현행 소스와 QEMU/libvirt 문서에서 가능한 기술 경로를 확인했다. 이 설계의 신규 VM 변환 경로는 방향 및 작업별 실환경 PASS를 받은 뒤 지원 상태로 표시한다.
