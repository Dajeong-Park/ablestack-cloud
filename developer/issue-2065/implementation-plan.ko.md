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

# Epic #2065 GPU/vGPU 통합 구현 계획

[상위 Epic #2065](https://github.com/ablecloud-team/ablestack-cloud/issues/2065)의 구현과 검증을 `dhslove/epic-2065-gpu-vgpu` 브랜치와 해당 통합 PR에서 관리한다. 하위 이슈 번호를 커밋에 남기고, 이슈별 인수 검증 결과를 통합 PR과 해당 이슈에 연결한다.

## 구현 원칙

- 공통 경로는 호스트가 보고한 장치 식별자, 기능, 프로필·수량과 호환 조건을 사용한다. 장치 모델명, 특정 PCI ID, A100 프로필명을 기능 활성화 기준으로 하드코딩하지 않는다.
- SR-IOV 활성화, mdev 생성, 벤더별 VFIO 프로필 설정 등 벤더·드라이버별 구현은 어댑터에 둔다. 지원 여부나 필요 조건을 판정할 수 없는 환경에는 생성·이관이 비활성화된 이유를 반환한다.
- 기존 수동 장치의 인벤토리, 컴퓨트 오퍼링과 VM 할당을 보존한다. 장치 생성·제거와 이관은 호스트의 실제 상태를 확인한 후 완료한다. 부분 실패와 응답 유실에도 기존 장치를 보존하고 검증 가능한 상태를 남긴다.
- A100은 실장비 검증의 기준 사례다. 공통 경로에는 다른 모델, 프로필, 지원 방식과 미지원 응답을 포함해 모델 변경에도 같은 판정이 나오는지 검증한다.
- 공개 Mold API의 사용자 기능을 추가하거나 동작을 변경할 때는 해당 이슈에 대응 UI를 함께 구현한다. 인수 검증은 UI에서 먼저 실행하고, API 요청·응답 및 호스트/libvirt 결과를 대조한다. API 전용 테스트는 보조 검증으로 수행한다.
- 개발 빌드는 로컬 WSL의 ext4 작업 트리에서 진행한다. 가능한 경우 변경 모듈과 필요한 의존 모듈만 빌드하고, 테스트 클러스터에는 변경 산출물만 배포한다. 배포 전에 빌드 커밋과 산출물을 대조하고, 배포 후 서비스와 실제 로드된 산출물을 확인한다.

## 순서와 작업 지점

| 순서 | 하위 이슈 | 선행 조건 | 시작점 |
| --- | --- | --- | --- |
| 1 · P0 | [#2066 호스트 준비와 SR-IOV 초기화·복구](https://github.com/ablecloud-team/ablestack-cloud/issues/2066) | 독립 착수 | 호스트 기능 감지, KVM 에이전트, 드라이버·부팅 순서 |
| 2 · P0 | [#2067 검색과 인벤토리 정합성](https://github.com/ablecloud-team/ablestack-cloud/issues/2067) | 독립 착수 | `gpudiscovery.sh`, GPU 통계 응답, `ResourceManagerImpl`, `GpuServiceImpl` |
| 3 · P1 | [#2068 장치 생성·제거 에이전트와 API](https://github.com/ablecloud-team/ablestack-cloud/issues/2068) | #2066, #2067 | GPU 관리자 명령, KVM 에이전트 wrapper, `GpuServiceImpl`, `GpuDeviceDaoImpl` |
| 4 · P1 | [#2069 호스트 GPU 화면과 운영 절차](https://github.com/ablecloud-team/ablestack-cloud/issues/2069) | #2068 | `GPUTab.vue`, `GPUDevicesTab.vue`, `GPUSummaryTab.vue`, 컴퓨트 오퍼링 폼 |
| 5 · P1 | [#2070 GPU/vGPU 실장비 인수 검증과 운영 문서](https://github.com/ablecloud-team/ablestack-cloud/issues/2070) | #2069 | 드라이버 설치부터 검색, UI 생성, VM 배포, 게스트 드라이버·CUDA·라이선스, 반환과 재부팅 복구 |
| 6 · P2 | [#2071 Mold vGPU 라이브 마이그레이션](https://github.com/ablecloud-team/ablestack-cloud/issues/2071) | #2070 | 호스트 후보 검사, `UserVmManagerImpl`, `VirtualMachineManagerImpl`, `LibvirtMigrateCommandWrapper` |

## #2066 호스트 준비 기준과 검증 순서

### 실장비 조회 기준

- 2026-12-01에 테스트 KVM 호스트 3대와 iDRAC을 OS의 DMI UUID·서비스 태그 및 로컬 IPMI 관리 주소로 교차 확인했다. 세 호스트 모두 Dell PowerEdge R740, BIOS 2.25.0, iDRAC 7.00.00.183이었다.
- 세 호스트에서 BIOS의 `ProcVirtualization`, `SriovGlobalEnable`, `MmioAbove4Gb`가 활성화돼 있었다. 펌웨어에 예약된 설정 변경이 없었으며, 조회한 작업은 모두 완료 상태였다. Linux에서도 `DMAR: IOMMU enabled`와 대상 GPU의 IOMMU 그룹을 확인했다. 각 호스트의 두 GPU는 NVIDIA 드라이버 580.159.01에 연결됐고, 각 PF의 VF는 0/16이었다.
- 테스트 호스트의 `/etc/systemd/system/nvidia-sriov.service`는 로컬 설치 유닛이다. 패키지가 제공하는 `sriov-manage`를 전체 GPU 대상으로 호출하며, systemd가 NVIDIA 매니저 서비스를 시작했다고 판단한 뒤 실행된다. 세 호스트 모두 `Cannot obtain unbindLock`이 매니저 내부의 시작 완료 로그보다 약 0.39–0.45초 빨랐다. 이미 확인한 유휴 PF의 부팅 후 재시도는 성공했다. 매니저 내부 준비가 끝나기 전 VF 활성화가 시작되는 가능성을 우선 재현하며, 잠금 점유 주체는 별도로 확인한다.
- [Dell R740 BIOS 설정](https://www.dell.com/support/manuals/en-sr/poweredge-r740/r740_bios_ism_pub/processor-settings-details?guid=guid-ac6a729a-e608-44b1-affc-e024f94b28c9&lang=en-us) · [Dell의 SR-IOV 및 MMIO 설정](https://www.dell.com/support/manuals/en-us/poweredge-r740xd/idrac_3.15.15.15_lc_ug/integrated-devices-screen?guid=guid-bc35c8ef-1c24-496c-bf82-a913265dd9f9&lang=en-us) · [NVIDIA KVM VF 준비 절차](https://docs.nvidia.com/vgpu/19.0/grid-vgpu-user-guide/installing-configuring-grid-vgpu.html#preparing-the-virtual-function-for-an-nvidia-vgpu-that-supports-sr-iov-on-a-linux-with-kvm-hypervisor)

### 구현 경계와 인수 검증

1. `gpudiscovery.sh`와 KVM 에이전트의 GPU 조회를 시작점으로 사용한다. 공통 조회는 PF 식별자, 커널 드라이버, IOMMU 그룹, VF 현재/최대 수량, 재확인된 장치·프로필 정보를 사용한다. 드라이버 미로드, IOMMU 미준비, VF 미활성, 지원 미확인 및 조회 실패를 각각 식별한다. 특정 BMC 시스템·모델명·PCI 주소나 Intel 부팅 플래그를 호스트 준비의 공통 판정 조건으로 삼지 않는다.
2. 벤더별 초기화 단계는 지원하는 드라이버의 준비를 직접 확인하고, 실제 호스트 상태를 다시 읽어 완료를 판정한다. NVIDIA 경로에서 대상 PF가 유휴인지 확인하고 벤더 도구로 해당 PF만 활성화한다. 일시적인 잠금 실패에는 시간과 횟수에 상한을 둔 재시도를 적용한다. 기존 VM이나 다른 PF의 동작을 확인하면서 동시에 접근하는 GPU 조회와 초기화의 영향을 계측한다. SR-IOV 없는 mdev와 미지원 조합은 별도 입력으로 검증한다.
3. 부팅 검증은 유지보수 상태의 테스트 호스트 한 대에서 진행한다. 매니저 준비, VF 활성화, 영구 mdev 복구, 에이전트 인벤토리 반영 순서와 시간을 기록한다. 이전 mdev UUID와 VM 할당이 유지되는지, 연결 실패·잠금·재시도 소진 시 이유가 명확한지 확인한다. 공유 스토리지 서비스와 다른 호스트의 상태도 전후 대조한다.
4. 펌웨어 변경이 필요한 환경에서는 운영 절차에서 iDRAC/Redfish 또는 IPMI로 물리 호스트 식별과 현재·예약 값을 먼저 확인한다. 영향 범위 확인 후 한 대씩 적용하고, 재부팅 뒤 BIOS 값과 OS의 IOMMU/VF 상태를 다시 확인한다. 제품의 장치 검색·할당은 BMC 연결이나 계정에 의존하지 않고 OS/에이전트 조회로 동작한다. 테스트 클러스터의 현재 펌웨어 기준값은 조회로 확정했다.

## 검증 기준

- 호스트와 관리 서버에서 검색 성공·부분 응답·실패를 구별하고 새 상태를 원본 장치 및 VM 할당과 대조한다. 생성·제거는 정상·동시 요청·타임아웃·부분 실패를 확인한다.
- UI와 API 결과를 같은 장치 UUID 또는 PCI 주소로 호스트·libvirt·게스트 기록과 연결한다. 기존 환경에서 영향을 받지 않아야 할 자원은 전후 목록으로 확인한다.
- 라이브 이관은 장치 상태 이관이 가능한 조합에만 제공한다. 대상 장치 예약, GPU 외 hostdev 보존, 양방향 CUDA 작업 지속, 취소·응답 유실 후 양쪽 상태 재확인을 검사한다. A100 전체 PCI 패스스루는 libvirt 거부가 실장비에서 확인됐다.
- libvirt 단독으로 `GRID A100-10C`의 양방향 이관 및 CUDA 메모리 상태 유지가 확인됐다. 이 근거는 Epic 본문에 있다. Mold에서는 호환성 판정, 이관 작업 상태·예약 처리와 라이선스 적용 워크로드를 별도로 검증한다.

준비 시점의 기준 브랜치는 `ablestack-europa`, 기준 커밋은 `fb0a46230db55e5c0660c5d975b9ee4597e90122`다.

- #2067은 호스트 GPU 화면의 재검색에서 시작해 결과를 확인한다. #2068은 생성·삭제 API와 해당 조작을 끝까지 실행할 수 있는 최소 UI를 함께 완료한다. #2069에서 해당 UI의 준비 상태 표시, 진행 및 실패 경험, 권한 및 운영 절차를 완성한다. #2071의 이관 검증은 VM 화면에서 시작한다.

## 호스트 GPU 초기화

KVM 호스트에서 `python3 gpu-device.py inspect`로 장치, 드라이버, IOMMU 그룹, VF 수량과 실제 mdev 프로필을 조회한다. 활성 VF가 0이면 사용 가능한 프로필이 아직 노출되지 않을 수 있다. 펌웨어 설정 및 드라이버 설치를 호스트에서 확인한 뒤 진행한다.

승인된 유휴 물리 GPU에서 `python3 gpu-device.py enable-sriov <PCI 주소>`를 실행한다. NVIDIA 경로는 벤더 도구를 호출하고, 실제 VF가 생겼는지 확인한다. 실행 중인 가상머신에 연결된 장치와 드라이버 준비 실패를 확인하며, 드라이버의 일시적인 잠금 오류만 제한된 횟수로 재시도한다.

부팅 초기화에 사용할 때는 로컬 서비스의 `ExecStart`를 `/usr/bin/python3 /usr/share/cloudstack-common/scripts/vm/hypervisor/kvm/gpu-device.py enable-configured /etc/cloudstack/agent/gpu-sriov.conf`로 설정한다. 설정 파일에는 운영자가 초기화를 허용한 GPU PCI 주소를 한 줄에 하나씩 기록한다. 서비스는 벤더 매니저 및 사용 중인 libvirt 서비스 또는 소켓 뒤에 실행하고, 기존 mdev 복원 서비스보다 먼저 실행하도록 배치한다. 개별 카드에서 오류가 나면 성공한 다른 GPU의 상태를 그대로 두고 실패한 카드와 이유를 반환한다.

## Mold 호스트에서 vGPU 사용

드라이버 설치, Mold 장치 생성·VM 배포, 게스트 검증 및 반환의 단계별 절차는 [GPU/vGPU 운영 절차](operations.ko.md)를 참조한다.

드라이버와 IOMMU를 확인한 뒤 **인프라스트럭쳐 → 호스트 → GPU → vGPU 장치 관리**를 연다. 물리 GPU를 선택하고 드라이버, IOMMU 그룹, 활성/최대 VF를 확인한다. 호환 어댑터와 미활성 VF가 보고되면 **GPU VF 준비**로 선택한 GPU만 초기화한다. 완료 메시지가 표시되면 드라이버가 제공한 프로필과 가용 수량을 다시 확인한다.

프로필과 수량을 선택해 vGPU를 생성한다. 지원되는 mdev에서는 재부팅 후 복원 여부를 선택할 수 있다. 생성한 프로필을 컴퓨트 오퍼링에 연결하고, VM과 호스트 인벤토리에 표시된 장치를 대조한다. VM에서 반환된 관리 장치는 같은 화면에서 제거한다. 초기화·생성·제거의 상태와 실패 사유를 화면에서 확인하고, 이벤트 조회 시 호스트와 장치 식별자를 대조한다.
