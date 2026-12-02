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

# Europa 디스크 오퍼링의 호스트 로컬 스토리지 지원

[Epic #2080](https://github.com/ablecloud-team/ablestack-cloud/issues/2080) · 기준 커밋 `41fe8b19a57709dfe891596c42c299dd6d90b919` · 2026-12-02

## 현재 동작

| 경로 | 최신 코드에서 확인한 동작 |
| --- | --- |
| Mold 오퍼링 추가·복제 | `Europa 방식 (기본)`을 선택하면 편집기가 `storagetype`을 `shared`로 설정한다. 폼의 Local 라디오 버튼과 편집기의 제출 검증이 Local 사용을 막는다. [디스크 오퍼링 폼](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/offering/DiskOfferingForm.vue#L69-L88) · [정책 편집기](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/components/offering/AllocationPolicyEditor.vue#L75-L92) |
| 관리 서버 | 생성 API는 `storagetype=local`과 `allocationpolicy`/`allocationformat`을 별도로 파싱한다. 볼륨·VM 사전 검증과 capability 조회에는 RBD와 SharedMountPoint(GFS2)만 대상이다. [API 요청](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/api/src/main/java/org/apache/cloudstack/api/command/admin/offering/CreateDiskOfferingCmd.java#L84-L98) · [오퍼링 등록](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/configuration/ConfigurationManagerImpl.java#L4904-L4933) · [사전 검증](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/server/src/main/java/com/cloud/storage/VolumeAllocationManagerImpl.java#L143-L214) |
| KVM 및 완료 처리 | KVM은 기본 호스트 로컬 풀을 `Filesystem`으로 등록한다. 명시적 정책의 생성·복사 분기와 완료 콜백의 적용 증거 검증은 GFS2·RBD를 전제로 한다. [로컬 풀 등록](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/LibvirtComputingResource.java#L5519-L5530) · [KVM 생성](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/KVMStorageProcessor.java#L2289-L2308) · [KVM 복사](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/KVMStorageProcessor.java#L2352-L2363) · [적용 증거](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/engine/storage/volume/src/main/java/org/apache/cloudstack/storage/volume/VolumeObject.java#L786-L825) |

일반 오퍼링의 설정 저장과 실제 이미지 생성은 별도 단계다. 완료 판정에는 오퍼링 저장 결과와 호스트에서 실행된 볼륨 배포 결과가 모두 필요하다.

## 지원 범위

- KVM의 `ScopeType.HOST` 및 `StoragePoolType.Filesystem`에 해당하는 로컬 Primary Storage를 대상으로 한다. 풀과 호스트의 실제 연결 관계를 확인한다.
- 디스크 오퍼링 추가·복제와 이를 사용한 빈 데이터 볼륨의 생성·연결, VM 생성 중 데이터 디스크 배포 및 연결 디스크 오퍼링을 사용한 템플릿 루트 배포를 다룬다. 독립 컴퓨트·시스템 오퍼링 정책의 지원 확대는 별도 변경 범위다.
- 기존 버전 1 정책 및 증거 모델을 확장한다. `storagetype=local`은 기존 열을 사용하고, 정책·형식은 기존 `allocation.*` details를 사용한다. DB 스키마 변경이나 데이터 백필 없이 적용한다. [기존 할당 계약](mold-volume-1424-allocation-contract.ko.md)
- 아래 조합은 구현 검증 대상이다. Agent가 해당 풀·호스트의 실제 파일시스템과 QEMU에서 검증한 조합만 활성화한다.

| 형식 | 기본 검증 대상 | 추가 검증 대상 |
| --- | --- | --- |
| RAW | `off` | `falloc`, `full` |
| QCOW2 | `metadata` | `falloc`, `full` |

RAW + `metadata`는 파라미터 오류로 처리한다. 오퍼링 작업은 암호화하지 않은 볼륨의 생성과 템플릿 복사부터 지원한다. 스토리지 간 VM 복제와 라이브 마이그레이션의 적용 범위 및 검증 순서는 [VM 스토리지 간 작업 설계](issue-2080-vm-cross-storage.ko.md)에 정리한다. 확장·스냅샷/백업 복원·가져오기는 작업별 기존 차단 또는 검증된 지원 조건을 적용한다.

## 구현 순서

1. **관리 서버 및 배치.** 디스크 오퍼링 생성·복제에서 요청 또는 상속한 저장소 유형과 정책을 함께 검증한다. 오퍼링 정의 단계는 요청 조합을 검증하고, 소비 단계는 존의 로컬 스토리지 활성화, 오퍼링 접근 범위, 태그, 용량, 호스트 상태 및 풀 연결을 검증한다. `VolumeAllocationManagerImpl`과 기존 로컬 allocator를 연결해 후보 검증과 최종 풀 선택에 동일한 제약을 적용한다. 단독 볼륨이 연결 시 물리적으로 생성되는 경우에는 VM 호스트를 기준으로 검증한다. 서로 다른 호스트에 속한 로컬 디스크의 제약을 한 VM 배치에 동시에 만족할 수 없으면 사전 검증에서 실패한다.
2. **KVM capability 및 실행.** 기존 v1 응답 형식을 사용하되 호스트 로컬과 공유 GFS2를 구별하는 백엔드 식별자를 사용한다. 로컬 adapter는 공유할 수 있는 QEMU 형식·크기·할당 검증을 재사용하고, 로컬 풀 판별과 이미지 경로 제약을 별도로 적용한다. 빈 이미지와 템플릿으로부터의 복사를 실제 작업별로 검증한다. 성공 응답의 볼륨 UUID/경로·풀·크기·형식·정책·실행 방법을 완료 콜백에서 대조한 뒤 적용 증거를 저장한다. 구 Agent, 불완전한 응답, 지원 조회 실패는 미지원으로 처리한다.
3. **오류 및 정리.** 선택한 풀 또는 호스트에서 조건을 만족하지 못하면 사유를 반환한다. 요청한 저장소 유형·이미지 형식·정책을 유지한다. 실패하거나 재시도할 때 기존 볼륨 파일을 보존하고, 해당 작업이 만든 임시 파일·이미지·볼륨 상태와 용량 예약을 정리한다. 태그나 풀 상태 변경처럼 사전 검증 뒤 일어나는 변화도 최종 실행 직전에 확인한다.
4. **Mold.** 디스크 오퍼링 추가·복제에서 Local 선택과 모드 전환 시 선택값을 보존한다. 기존 API에서 지원 여부를 확인할 수 없는 경우에는 사유를 보여 준다. `AllocationPolicyEditor`의 Local 동작은 디스크 오퍼링에 한해 활성화한다. 출력·소비 화면은 실제 로컬 풀과 호스트의 검증 결과를 사용한다. 풀 선택 및 조회는 GFS2/RBD만 가정하는 `volumeAllocation.js`의 분기를 확장하고, 역할별 API 권한과 로컬 볼륨의 호스트 제약을 반영한다. [UI 풀 필터 및 capability 조회](https://github.com/ablecloud-team/ablestack-cloud/blob/41fe8b19a57709dfe891596c42c299dd6d90b919/ui/src/utils/volumeAllocation.js#L75-L113)

## 검증 및 완료 기준

| 시나리오 | 확인 근거 |
| --- | --- |
| 오퍼링 추가·복제 | Mold에서 Europa + Local 저장·재조회, 모드/스토리지 유형/형식 전환, 고정·사용자 지정 크기, API와 목록·상세의 Local 및 정책 일치 |
| 데이터 디스크 | 두 KVM 호스트의 다른 로컬 풀을 구분하고, 지정한 호스트에서 데이터 볼륨 생성·연결·쓰기·읽기·분리·삭제를 확인 |
| 템플릿 루트 | 연결 디스크 오퍼링으로 VM을 생성하고 대상 호스트·풀·형식·논리 크기·게스트 부팅을 확인. 같은 호스트를 요구하는 ROOT/DATA 배치도 확인 |
| 정책과 실제 이미지 | API/DB에서 요청·적용 증거 대조, 호스트에서 `qemu-img info` 및 해당 정책의 할당 관측값 확인, 게스트 데이터 체크섬 일치 |
| 실패·재시도 | 존 로컬 비활성화, 태그·용량·권한 불일치, 다른 호스트/풀, 미지원 정책, 구 Agent, 작업 중단 이후 재시도에서 공유 풀 또는 다른 정책으로 전환되지 않고 작업 소유의 잔류 자원이 정리되는지 확인 |
| 회귀 | 기존 Local 및 공유 GFS2/RBD 오퍼링에서 오퍼링 조회, 볼륨 생성, 기존 VM 배치 흐름을 확인 |

변경한 Maven 모듈만 WSL ext4에서 빌드하고 해당 모듈과 UI의 관련 테스트를 실행한다. 실환경 검증 시 KVM 로컬 풀 활성 상태와 소유 호스트를 먼저 확인하고 신규 QA 자원의 UUID를 기록한다. Epic 종료 전 지원 조합과 실제 결과를 PR에 기록한다.
