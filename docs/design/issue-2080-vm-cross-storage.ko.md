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

# 스토리지 간 VM 복제와 라이브 마이그레이션

[Epic #2080](https://github.com/ablecloud-team/ablestack-cloud/issues/2080) · 제품 소스 기준 `41fe8b19a57709dfe891596c42c299dd6d90b919` · 2026-12-02

호스트 로컬 디스크 오퍼링에서 생성한 볼륨을 포함해, 한 KVM 존 안의 서로 다른 Primary Storage 풀 사이에서 가상머신을 복제하거나 실행 상태로 이동하는 범위를 검토했다. 대상은 호스트 로컬 Filesystem, 공유 GFS2(SharedMountPoint), Ceph RBD다. [호스트 로컬 디스크 오퍼링 설계](issue-2080-europa-local-disk-offering.ko.md)

## 가상머신 복제

### 현재 소스

- Mold 복제 폼과 `cloneVirtualMachine` API에 대상 호스트·풀·디스크 오퍼링 매핑 입력이 없다. API의 `zoneids`는 원본 존만 허용한다. UI의 Full/Linked 선택은 원본이 RBD로 표시될 때 노출되며, 서버의 Linked 검사는 모든 원본 디스크의 풀 유형을 확인한다. [Mold 복제 폼](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/CloneVM.vue#L96-L112) · [복제 API](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/api/src/main/java/org/apache/cloudstack/api/command/user/vm/CloneVMCmd.java#L60-L93) · [원본 범위 검증](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L11827-L11865)
- Europa 명시적 정책 검사는 디스크마다 원본 풀의 GFS2·RBD 지원과 원본 형식·정책을 검사한다. 명시적 스냅샷 복제는 저장소를 원본 Primary 스냅샷의 풀로 지정하며, KVM의 RBD 경로도 원본과 대상 풀 UUID가 같아야 한다. RBD RAW의 `off`는 Linked를 사용할 수 있고 명시적 `full`은 독립 복제가 필요하다. [복제 사전 검증](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L11972-L11997) · [스냅샷 대상 풀 결정](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/orchestration/src/main/java/org/apache/cloudstack/engine/orchestration/VolumeOrchestrator.java#L620-L632) · [KVM RBD 정책 복제](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/KVMStorageProcessor.java#L3574-L3607) · [복제 정책 계약](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/api/src/main/java/com/cloud/storage/VolumeAllocationClone.java#L22-L40)
- 별도의 GFS2 fast clone/복사 경로는 ROOT/DATA가 같은 SharedMountPoint 풀에 있어야 성립하며 그 풀에서 동작한다. 명시적 RAW 소스의 해당 경로는 정지 상태를 요구한다. KVM에는 기존 RBD 스냅샷을 다른 유형 풀로 복사하는 개별 디스크 분기도 있다. 이 분기는 교차 풀 VM 복제 요청, 대상 호스트 배치, 여러 디스크의 정책·완료 검증까지 제공하지 않는다. [GFS2 풀 선택](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L12422-L12441) · [GFS2 복제 조건](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L12858-L12879) · [기존 스냅샷 복사 분기](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/KVMStorageProcessor.java#L3613-L3643)

### 개선 방향

1. 선택형 대상 호스트와 ROOT/DATA별 대상 풀·필요시 대상 디스크 오퍼링을 계획한다. 기존 입력 생략 요청은 현재 동작을 사용한다. 원본 존·계정, 접근 권한, 오퍼링 사용 범위·태그·크기, 대상 풀 가용량, 로컬 풀 소유 호스트와 모든 디스크의 공통 기동 호스트를 사전 확인한다. 로컬↔공유에서 동등한 할당 계약을 가진 대상 오퍼링을 선택할 수 있게 한다. 실행 시 다시 검증하며 배치 결정을 복제 배치 요청 지문에 포함해 같은 재시도 키로 대상이 바뀌는 것을 막는다. [현재 배치 요청 지문](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/VmCloneBatchManager.java#L203-L214)
2. 교차 풀은 **독립 Full 복제**부터 지원한다. 정지 VM의 안정된 원본으로 시작하고, 실행 중 원본은 기존 백업·스냅샷 보호 조건을 만족하면서 ROOT/DATA가 하나의 일관된 시점에 고정되는 조합부터 확장한다. 대상 Agent가 읽을 수 없는 호스트 로컬 원본은 원본 소유 호스트에서 검증한 전송 경로를 사용한다. 기존 Linked와 GFS2 fast clone 경로는 해당 원본 풀과 backing 관계에 대한 회귀 검증에 포함한다.
3. 첫 단계에서는 원본 형식·논리 크기·할당 정책을 유지한다. 대상 이미지의 실제 형식, 데이터, backing 독립성, 적용 정책을 확인한 뒤 새 복제 볼륨의 증거를 기록한다. 모든 디스크가 검증되면 VM과 장치 순서를 확정한다. 실패 시 배치 항목에 속한 새 이미지·스냅샷·볼륨만 정리하고 원본과 이미 완료한 항목은 보존한다.

## 가상머신 라이브 마이그레이션

### 현재 소스

- Mold의 Migrate Wizard는 호스트 선택 뒤 전체 또는 볼륨별 풀 선택을 제공하고 `migrateVirtualMachineWithVolume`에 `migrateto`를 보낸다. 전체 풀 선택은 존 목록을 사용하고 볼륨별 UI에는 대상 클러스터 ID를 넘긴다. 관리 오케스트레이션에는 대상 호스트–풀 연결 검사가 있지만, 화면에는 출발/도착 풀·형식·할당 정책까지 검증한 볼륨별 후보가 없다. 자동 할당 후보는 `requiresstoragemigration`, 실제 제출 분기는 API가 반환하는 `requiresStorageMotion`을 읽어 판정이 어긋날 수 있다. [대상 풀 선택 UI](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/MigrateWizard.vue#L100-L135) · [풀 조회](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/view/StoragePoolSelectView.vue#L184-L212) · [호스트 응답 필드](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/api/src/main/java/org/apache/cloudstack/api/response/HostForMigrationResponse.java#L26-L34) · [자동 할당 후보](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/MigrateWizard.vue#L255-L273) · [마이그레이션 요청](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/views/compute/MigrateWizard.vue#L328-L365) · [대상 호스트–풀 검증](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/orchestration/src/main/java/com/cloud/vm/VirtualMachineManagerImpl.java#L3755-L3770)
- 실행 중 VM의 스토리지 동반 요청은 `UserVmManagerImpl`, `VolumeOrchestrator`, `VolumeServiceImpl`에서 명시적 할당 정책에 대해 차단된다. 호스트만 이동하는 공유 스토리지 경로, 정지 VM의 스토리지 이동, 독립 볼륨 이동은 호출 경로가 다르다. 현재 VM 스토리지 동반 경로는 같은 호스트를 거절하며, 일반 KVM의 별도 실행 중 볼륨 API도 StorPool/PowerFlex 특수 경로 외의 조합에는 다른 호스트로의 VM 이동을 요구한다. [실행 중 VM 정책 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L8976-L9005) · [오케스트레이션 재검증](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/orchestration/src/main/java/org/apache/cloudstack/engine/orchestration/VolumeOrchestrator.java#L1977-L1989) · [스토리지 서비스 재검증](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/volume/src/main/java/org/apache/cloudstack/storage/volume/VolumeServiceImpl.java#L2819-L2826) · [호스트 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L8819-L8844) · [실행 중 개별 볼륨 이동 조건](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/storage/VolumeApiServiceImpl.java#L4155-L4175)
- 기존 비관리 KVM 전략은 주로 Filesystem·CLVM 계열 원본과 별도의 같은 클러스터 NFS 조합을 다룬다. 일반 파일 경로는 QCOW2를 기본으로 구성하고, 공통 완료 처리도 CLVM만 RAW로 기록한다. libvirt 경로의 비공유 디스크 전체 전송은 재사용 후보지만, 이 분기만으로 GFS2↔Local, RBD 간 이동 또는 RBD↔파일의 형식·할당 보존이 성립하지 않는다. [비관리 KVM 전략 선택](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/datamotion/src/main/java/org/apache/cloudstack/storage/motion/KvmNonManagedStorageDataMotionStrategy.java#L82-L114) · [파일 디스크 XML 정보](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/datamotion/src/main/java/org/apache/cloudstack/storage/motion/KvmNonManagedStorageDataMotionStrategy.java#L146-L156) · [완료 및 볼륨 메타데이터 처리](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/datamotion/src/main/java/org/apache/cloudstack/storage/motion/StorageSystemDataMotionStrategy.java#L2491-L2527) · [libvirt 동반 전송](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/MigrateKVMAsync.java#L114-L145)
- 시간 초과 시 현재 코드는 대상 VM의 전원 상태를 성공 판정에 쓸 수 있고, Agent에는 libvirt 성공 직후 원본 파일을 정리하는 분기가 있다. 새 지원 경로에서는 이 두 지점을 정책 증거·디스크 매핑·원본/대상 실행 상태 확인과 연결해야 한다. [시간 초과 처리](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/datamotion/src/main/java/org/apache/cloudstack/storage/motion/StorageSystemDataMotionStrategy.java#L2201-L2224) · [원본 스토리지 정리](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/wrapper/LibvirtMigrateCommandWrapper.java#L334-L350)

### 개선 방향

1. **다른 호스트 간 VM+스토리지 이동을 우선한다.** 기존 `migrateto` 계약을 사용하고, 볼륨마다 원본/대상 유형·풀·장치·형식·정책·대상 호스트를 확정한다. 이동하는 볼륨과 대상에서도 기존 공유 풀을 그대로 쓰는 볼륨을 구분한다. 자동 할당과 제출 분기에 동일한 호스트 응답 필드를 사용한다. UI 후보 조회와 API 실행·작업 큐에 같은 규칙을 적용하고 VM 상태, CPU/네트워크 호환, 보호·백업·스냅샷·블록작업, 호스트·풀 연결, 가용량과 Agent capability를 재확인한다.
2. **대상 생성 및 실행을 실제 형식에 맞춘다.** 검증한 조합만 사전 차단을 통과시키고, 대상 호스트의 풀에서 형식·정책에 맞는 이미지를 준비한 뒤 전체 디스크 전송과 VM 전환을 실행한다. XML과 결과는 대상 경로·형식·디스크 매핑이 계획과 일치하는지 검사한다. 공통 QCOW2 가정과 로컬↔공유 오퍼링 자동 탐색은 대상의 검증된 동등 계약으로 대체한다. libvirt의 비공유 디스크 이동도 대상 이미지 형식과 크기 준비, 전송 대상 디스크 선택이 필요하다. [libvirt 비공유 스토리지 마이그레이션](https://www.libvirt.org/migration.html#migration-of-vms-using-non-shared-images-for-disks)
3. **성공 확인 뒤 원본을 정리한다.** 대상 VM의 실행 상태와 도메인 XML, 모든 디스크의 물리 위치·크기·형식·적용 증거 및 원본에서 게스트 쓰기가 중지된 상태를 대조한다. 그 후 VM/볼륨의 공개 UUID·장치 순서·연결 관계를 유지하면서 데이터 위치와 증거를 전환한다. 응답 유실 및 관리 서버 재시작 시 두 호스트를 재조회해 작업 상태를 조정한다. 전환 전 실패는 원본 실행·데이터를 보존하고 작업 소유 대상만 정리한다. 전환 이후 불확실한 상태에서는 확인 전 원본 삭제나 양쪽 동시 기동을 막는다. [기존 볼륨 UUID 이관과 원본 정리](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/volume/src/main/java/org/apache/cloudstack/storage/volume/VolumeServiceImpl.java#L2284-L2314)
4. **같은 호스트의 스토리지 이동도 타당성을 검증한다.** 현재 VM+스토리지 API의 호스트 간 이동과 별도로, libvirt 블록 작업의 대상 준비·동기화·전환을 검증한다. 여러 디스크 중 일부가 먼저 전환되거나 Agent 응답이 유실될 때 VM 전체의 디스크/DB 상태를 복구할 수 있는지 확인한 뒤 같은 Epic에서 지원 여부를 결정한다. PowerFlex의 개별 볼륨 블록 복사 코드는 참고점이다. [PowerFlex 블록 복사 분기](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/wrapper/LibvirtMigrateVolumeCommandWrapper.java#L117-L172)

## 구현 우선순위와 검증 범위

아래는 구현과 실환경 검증을 시작할 순서다. 단계별 통과 조합만 제품에서 활성화하며, 양방향 조합은 각각 시험한다.

| 스토리지 조합 | VM 복제 | VM 라이브 마이그레이션 |
| --- | --- | --- |
| Local A ↔ Local B | 정지 VM Full 우선. 두 호스트 간 대상 로컬 풀 및 기동 호스트 확인 | 실행 중 우선 검증. 대상 호스트의 Filesystem, RAW `off` / QCOW2 `metadata`를 각각 확인 |
| Local ↔ GFS2 | 정지 VM Full 우선. 같은 형식·정책과 양방향 호스트 접근 검증 | Local↔Local 기준 통과 후 같은 형식·정책의 파일 풀 간 양방향 검증 |
| 서로 다른 GFS2 풀 | 같은 형식·정책의 Full | 대상 풀과 호스트가 바뀌는 검증. 같은 공유 풀 호스트 이동은 회귀 |
| Local 또는 GFS2 ↔ RBD, 서로 다른 RBD 풀 | 공통 RAW `off`부터 검증. `full`은 양쪽 적용 증거 확인 후 확대 | RAW `off`의 양방향 전송·XML·완료 계약을 검증한 후 활성화. `full`은 실제 할당 유지 검증 필요 |
| QCOW2 ↔ RBD RAW | Local/GFS2 QCOW2 ↔ RBD RAW의 정지 VM 독립 Full 변환부터 검증. 대상 오퍼링·형식·정책을 명시 | 같은 변환 경로로 정지 VM 스토리지 이동을 우선 검증. 실행 중 이동은 호스트 간 전송, 게스트 쓰기 동기화, 대상 XML과 전환·복구를 양방향으로 검증한 조합부터 활성화 |

[기존 작업, 이벤트 진행·중단, 양방향 변환의 보완 설계](epic-2080/vm-operation-review.ko.md)를 함께 적용한다.

- **복제 합격 기준** — ROOT와 두 개 이상의 DATA를 대상으로 VM/볼륨 UUID 신규 발급, 장치 순서, 크기·형식·정책, guest 데이터 체크섬, 원본·복제본 각자의 기동, Full 대상의 backing 독립성을 확인한다. 다건 복제에서 일부 실패 후 재시도와 기존 동일 풀 Full/Linked를 검증한다.
- **라이브 합격 기준** — 부하 중인 VM에 연속 I/O와 네트워크 트래픽을 주고 전환 구간과 최대 중단 시간을 기록한다. VM/볼륨 공개 UUID, 장치 순서, 대상 XML·풀·이미지, 종료 시점까지의 데이터, 새 정책 증거가 일치해야 한다. 공유 풀 유지와 이동 디스크가 혼합된 사례, 동일 풀 호스트 이동 경로도 확인한다.
- **실패 합격 기준** — 지원하지 않는 정책, 대상 호스트가 볼 수 없는 로컬 풀, 용량/태그/권한 불일치, 구 Agent, 스냅샷·보호 작업 중 요청을 사전에 막는다. 대상 준비·전송·전환·DB 확정의 각 단계에서 중단 또는 응답 유실 뒤 원본 권위/가용성, 양쪽 중복 실행 여부, 작업 소유 임시 자원 정리와 재시도를 확인한다.

이번 검토는 코드와 기존 계약을 대조한 것이다. 실환경 합격 결과는 구현 단계에서 각 풀·호스트와 QEMU/libvirt 버전을 기록해 추가한다.
