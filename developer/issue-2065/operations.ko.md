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

# Mold KVM GPU와 vGPU 운영 절차

## 1. 호스트 준비

1. 장치 제조사의 지원표에서 하이퍼바이저 OS, 커널, libvirt/QEMU, 물리 GPU, 호스트·게스트 드라이버와 사용하려는 모드의 조합을 확인한다. 같은 GPU에 전체 PCI 패스스루와 vGPU를 동시에 구성하지 않는다.
2. 호스트의 VM을 다른 검증된 호스트로 옮기거나 정지한다. 서버 펌웨어에서 CPU 가상화, IOMMU와 Above 4G MMIO를 준비하고, SR-IOV 방식이면 SR-IOV도 켠다. iDRAC/Redfish 변경을 적용하는 경우 물리 호스트를 확인하고 한 대씩 재부팅한다. 부팅 후 커널이 대상 GPU의 IOMMU 그룹을 제공하는지 확인한다.
3. 장치 제조사의 승인된 설치 패키지를 준비한다. NVIDIA vGPU의 EL 계열 KVM 호스트에는 해당 OS·커널용 **NVIDIA Virtual GPU Manager** RPM을 설치한다. 의존 모듈을 만드는 설치 방식이면 실행 커널과 일치하는 헤더 및 빌드 도구를 먼저 설치한다. ABLESTACK의 패키지 관리자가 `aspm`인 환경에서는 현장 패키지 절차를 따른다. Secure Boot 환경은 서명된 드라이버 또는 승인된 서명 키를 사용한다. 설치 프로그램이 요구한 경우 호스트를 재부팅한다. [NVIDIA Virtual GPU Manager 설치](https://docs.nvidia.com/vgpu/19.0/grid-vgpu-user-guide/installing-configuring-grid-vgpu.html) · [NVIDIA 지원 플랫폼](https://docs.nvidia.com/vgpu/19.0/product-support-matrix/red-hat-el-kvm.html)
   NVIDIA 배포 패키지가 DKMS를 사용하는 Ubuntu KVM 예시는 다음과 같다. EL 계열에서는 해당 커널용 Virtual GPU Manager RPM을 준비하고 환경에서 사용하는 패키지 관리자로 설치한다.

   ```bash
   sudo apt install linux-headers-$(uname -r) dkms
   sudo apt install ./nvidia-vgpu-host.deb  # 실제 호스트 패키지 파일 이름으로 바꾼다
   # EL 계열의 예
   sudo dnf install ./nvidia-vgpu-host.rpm  # 실제 호스트 패키지 파일 이름으로 바꾼다
   ```

4. NVIDIA 호스트 예시에서 아래 명령으로 드라이버, 매니저, 커널 및 관리 도구 상태를 함께 확인한다. 제조사 서비스가 소켓을 열기 전에 VF 초기화를 앞당기면 드라이버 잠금 오류가 날 수 있다. 부팅 설정을 사용할 때는 제조사 매니저와 libvirt 소켓을 먼저, 승인된 PF의 VF 준비를 다음, 영구 mdev 복원을 마지막에 배치한다.

```bash
uname -r
sudo lspci -Dnnk
sudo dmesg | grep -Ei 'DMAR|IOMMU'
nvidia-smi
systemctl status nvidia-vgpu-mgr.service
sudo virsh -c qemu:///system version
sudo python3 /usr/share/cloudstack-common/scripts/vm/hypervisor/kvm/gpu-device.py inspect
```

호스트 절차와 지원 조합에 따라 제조사 패키지가 등록한 서비스를 활성화한다. `inspect`에서 장치별 커널 드라이버, IOMMU 그룹, 현재/최대 VF, 장치 모드 및 프로필을 확인한다. 호스트가 보고한 모드와 지원표가 일치하는 경우에 사용을 시작한다.

| 모드 | 호스트 준비 | Mold 할당 단위 |
| --- | --- | --- |
| 전체 PCI 패스스루 | 유휴 PF와 IOMMU 그룹. 해당 PF의 vGPU 및 VF 할당을 해제한 뒤 제조사의 패스스루 절차를 따른다. | 물리 PCI 주소 |
| 레거시 mdev | 드라이버가 PF의 `mdev_supported_types`로 프로필을 보고한다. | mdev UUID |
| SR-IOV + mdev | 지원되는 PF의 VF를 먼저 활성화한다. 드라이버가 각 VF에 mdev 프로필을 보고한다. | mdev UUID |
| 벤더별 VFIO | 선택한 드라이버가 VF의 현재/지원 프로필을 제공해야 한다. 해당 OS·드라이버 조합의 별도 실장비 인수 뒤 운영에 활성화한다. | VF PCI 주소 |

### NVIDIA VF 부팅 설정

**Mold에서 부팅 설정 자동 준비**

관리 대상 KVM 호스트를 연결하거나 GPU 인벤토리 등록·갱신을 완료하면 에이전트가 호스트의 SR-IOV 용량, IOMMU, 드라이버와 지원되는 초기화 도구를 확인한다. 준비된 호스트에는 Mold가 부팅 서비스를 구성한다. 신규 호스트에서 초기화 대상으로 지정한 GPU가 없으면 목록은 비어 있다.

1. **인프라스트럭쳐 → 호스트 → 호스트 상세 → GPU**에서 물리 GPU 행의 **부팅 시 VF 설정**을 확인한다.
2. 행 작업의 **부팅 시 VF 복원 설정**에서 현재 대상과 마지막 부팅 결과를 확인한다. 호환되는 기존 수동 설정은 기존 PCI 주소 목록을 확인한 뒤 **기존 설정 인수**로 가져올 수 있다. 다른 부팅 유닛이나 사용자 정의 drop-in은 운영자가 정리한 뒤 설정 적용을 재시도한다.
3. **다음 부팅에 VF 복원**을 체크하거나 **호스트에 새 vGPU 만들기**에서 **재부팅 후 복원**을 선택한다. 영구 mdev가 필요한 PF는 설정 목록에 남는다. 다음 부팅에 적용하며 현재 VF와 VM은 유지한다.
4. 계획 재부팅 후 물리 GPU 행과 대화상자의 **마지막 부팅 결과**, VF 수, 기존 vGPU UUID와 Mold 할당을 확인한다. 장치 교체와 준비 시간 초과 등으로 실패한 GPU는 대화상자에서 오류를 확인한다.

**수동 적용과 복구**

호스트에 설치돼 있는 `nvidia-sriov.service`의 실행 순서와 현재 VF 구성을 확인한다. `/etc/cloudstack/agent/gpu-sriov.conf`에 부팅 때 VF를 활성화할 물리 GPU PCI 주소를 한 줄에 하나씩 작성한다. 전체 GPU 패스스루 전용 호스트는 빈 목록을 사용한다. Mold UI에서 활성화한 VF를 부팅 후에도 사용할 경우 해당 물리 GPU 주소를 목록에 추가한다. 기존 vGPU를 복구할 때는 활성 장치와 Mold 할당을 대조하고, 같은 VF에 자동 시작 정의가 여러 개 있으면 현재 할당과 libvirt 참조를 대조한다. 참조가 없는 충돌 정의는 백업하고 `mdevctl modify --uuid <UUID> --parent <VF 주소> --manual`로 자동 시작만 끈다.

RPM과 DEB의 공통 패키지는 아래 템플릿을 호스트의 KVM 스크립트 디렉터리에 제공한다. 이 템플릿은 로컬 `nvidia-sriov.service`가 있는 NVIDIA 호스트에서 사용한다. 패키지 설치만으로 부팅 서비스를 생성하거나 PF 목록을 설정하지 않는다. 기존 유닛과 drop-in, PF 목록을 백업한 뒤 승인된 호스트에서 명시적으로 적용한다.

```bash
sudo install -D -m 0644 \
  /usr/share/cloudstack-common/scripts/vm/hypervisor/kvm/nvidia-sriov-mold.conf \
  /etc/systemd/system/nvidia-sriov.service.d/10-mold-gpu.conf
sudo systemctl daemon-reload
sudo systemctl is-enabled nvidia-sriov.service
sudo systemctl show nvidia-sriov.service -p ExecStart -p After -p Before -p DropInPaths
```

기존 부팅 서비스가 비활성화되어 있으면 승인된 설정을 확인한 뒤 `sudo systemctl enable nvidia-sriov.service`로 다음 부팅에 적용한다. 해당 호스트가 사용하는 libvirt 서비스 또는 소켓의 활성화 상태를 확인한다. 대상 PF가 있으면 부팅 도구가 libvirt의 VM 목록 조회가 응답할 때까지 최대 60초간 기다린 뒤 초기화를 시작한다. 준비 시간이 초과되면 어느 PF도 변경하지 않고 서비스 로그에 실패를 남긴다. 드라이버 업데이트나 재부팅이 필요한 경우 클러스터의 호스트를 한 대씩 작업한다. 부팅 후 서비스 성공, 선택한 PF의 VF 수, 활성 mdev UUID와 Mold 할당을 대조한다.

## 2. Mold에서 장치와 오퍼링 준비

1. **인프라스트럭쳐 → 호스트 → 호스트 상세 → GPU**에서 **검색한 장치 등록**을 열고 호스트 검색 결과에서 등록할 장치를 선택한다. 주소를 알고 있으면 **고급 → 주소·UUID로 장치 등록**을 사용해 호스트와 대조한다. 검토 화면에서 선택한 장치를 등록한다. GPU 탭이 열리면 호스트 검색 미리보기를 시작하며, 최근 20초 동안의 결과를 재사용한다. **호스트 다시 검색**으로 현재 상태를 확인할 수 있다.
2. 상위 물리 GPU 행의 작업 메뉴에서 **프로필 용량 보기**로 드라이버, IOMMU 그룹과 VF 수를 확인한다. VF 초기화가 필요한 경우 같은 행의 **VF 활성화**를 실행한다. 완료 후 활성 VF 수와 프로필별 추가 생성 수량 또는 최대 상한을 확인한다. PF 전체 수량을 계산할 근거가 부족하면 수량 산정 불가가 표시된다. 이미 등록된 장치 중 VM에 할당할 수 있는 수량도 개별 항목에서 확인한다. 레거시 mdev는 프로필이 제공되는 PF에서 장치를 생성한다.
3. 프로필, 수량과 재부팅 복원 옵션을 선택하고 물리 GPU 행의 **호스트에 새 vGPU 만들기**를 실행한다. 성공 알림과 인벤토리의 `Free` 장치를 확인한다. 전체 패스스루는 유휴 물리 장치의 `passthrough` 프로필을 사용한다.
4. **서비스 오퍼링 → 컴퓨트 오퍼링 → 컴퓨트 오퍼링 추가 → 고급 옵션 → GPU 및 배포 플래너**에서 GPU 카드, 프로필과 수량을 고른다. 필요한 접근 범위 및 공유 스토리지 조건을 설정한다.
5. **컴퓨트 → 가상머신 → 가상머신 추가**에서 대상 Zone, 이미지, 오퍼링과 네트워크를 선택한다. 관리자는 인수 중 호스트를 명시할 수 있다. VM이 실행되면 VM과 호스트 GPU 탭에서 할당을 확인한다. API `listGpuDevices`와 해당 VM의 `virsh dumpxml`에서 mdev UUID 또는 PCI 주소를 대조한다.

GPU 표의 **GPU 사용률**에서 물리 GPU 또는 실행 중인 VM에 연결된 vGPU의 상세 사용량을 연다. 측정값이 제공되는 지표의 수집 시각과 최근 사용률을 확인한다. 사용량을 조회하는 동안의 최근 표본은 관리 서버에 최대 15분간 보관된다. 장치별 사용률을 제공하지 않는 조합은 미지원으로 표시한다.

## 3. 게스트 드라이버와 연산 확인

1. 게스트 OS와 호스트 Virtual GPU Manager에 호환되는 게스트 드라이버를 준비한다. NVIDIA Linux vGPU의 예에서는 승인된 GRID Linux 게스트 드라이버를 설치하고, 맞는 커널 모듈을 로드한 뒤 재부팅한다. 전체 PCI 패스스루에서는 해당 워크로드와 GPU를 지원하는 물리 GPU 게스트 드라이버를 선택한다.
2. 게스트에서 `lspci -nn`으로 장치를 확인하고 `nvidia-smi`에서 드라이버, GPU 이름과 메모리 용량을 대조한다. Linux vGPU는 조직의 NVIDIA CLS/DLS에서 발급한 클라이언트 토큰을 게스트의 `/etc/nvidia/ClientConfigToken`에 넣고 `/etc/nvidia/gridd.conf`에 `FeatureType=1`을 설정한 뒤 `sudo systemctl restart nvidia-gridd`를 실행한다. 게스트의 `nvidia-smi -q`에서 라이선스 상태를 확인한다. [NVIDIA 19 클라이언트 라이선스](https://docs.nvidia.com/vgpu/19.0/pdf/grid-licensing-user-guide.pdf#page=12)
3. 실제 CUDA 커널을 실행한다. 가령 게스트에서 CUDA Driver API로 작은 정수 증가 커널을 실행하고 GPU 메모리의 결과를 호스트 메모리로 되가져와 여러 회차의 예상값과 비교한다. 드라이버가 장치를 보고하는 결과와 실제 CUDA 계산 결과를 함께 기록한다.

## 4. 정지, 재시작, 반환 및 복구

1. VM을 Mold에서 정지하고 GPU 할당 유지 여부를 확인한다. `gpu.detach.on.stop=false`인 경우 정지된 VM의 GPU 할당을 유지한다. VM을 다시 시작한 뒤 기존 장치 식별자를 확인한다.
2. 할당 해제가 예정돼 있다면 기존 정책에 따라 VM 삭제와 expunge를 완료하여 장치가 `Free`로 반환되는 것을 확인한다. 미할당 vGPU 행에서 **호스트 vGPU 제거**를 선택한다. **장치 등록 해제**는 장치를 호스트에 유지하고 인벤토리 기록을 지운다. 할당되거나 예약된 장치는 제거할 수 없다.
3. 영구 mdev는 빈 테스트 호스트에서 재부팅 후 활성 VF, `mdevctl list --defined`, sysfs UUID, Mold 인벤토리를 대조한다. 기존 VM과 장치가 영향을 받지 않았는지 확인한다.
4. 성공·실패·부분 실패의 호스트, PF, 요청 대상, 수행자 및 결과를 Mold 이벤트에서 확인한다. 드라이버 잠금은 일시 오류에 한해 제한된 재시도가 이루어진다. 용량 부족, 다른 작업과 충돌, 호스트 연결 오류가 날 때는 재검색과 실제 장치를 대조하고, 동일한 생성 요청의 재전송이 새 장치를 만들지 않는지 확인한다.

## 테스트 클러스터 인수 기록

| 조합 | Mold와 호스트 대조 | 게스트 결과 |
| --- | --- | --- |
| SR-IOV + mdev | 호스트 GPU 화면에서 선택한 PF를 VF 0개에서 16개로 준비하고 `GRID A100-20C`를 생성했다. 오퍼링과 VM을 UI에서 생성했고, API의 장치 UUID와 libvirt의 mdev UUID가 일치했다. | Rocky Linux 게스트에서 NVIDIA 580.173.02, 20GiB 장치 및 실제 CUDA 카운터 1–119를 확인했다. DLS와 통신한 뒤 서버가 Compute Server 풀 없음으로 라이선스 요청을 거부했다. 게스트 장치 인수는 완료했으며, 드라이버·라이선스 최종 검증은 #2075에서 진행한다. |
| 전체 PCI 패스스루 | GPU의 `passthrough` 프로필로 Mold에서 VM을 시작했다. 호스트의 물리 PCI 주소와 libvirt `hostdev`를 대조했다. | NVIDIA 580.173.02가 A100 40GiB를 인식했다. MIG가 꺼진 장치에서 CUDA 카운터가 1–132까지 일치했다. MIG가 켜진 장치에서는 `cuInit`이 `CUDA_ERROR_NO_DEVICE`를 반환했다. 두 카드의 기존 MIG 상태를 보존했다. |
| 벤더별 VFIO | 테스트 물리 호스트를 iDRAC의 1회 ISO 부팅으로 Ubuntu 24.04.5 KVM에서 켰다. 커널은 `6.8.0-151-generic`, libvirt는 `10.0.0`, NVIDIA Virtual GPU Manager는 `580.159.01`이었다. 유휴 PF의 VF 16개를 준비하고 드라이버가 제공한 프로필을 한 VF에 설정했다. Mold 검색 스크립트가 같은 VF 주소와 프로필을 반환했다. | libvirt의 실제 테스트 VM에서 NVIDIA PCI 장치가 보였다. 실행 중에는 제거가 거부됐고 VM 종료 후 제거 시 드라이버와 Mold 검색에서 프로필이 사라졌다. 이 시험은 별도 Ubuntu 호스트의 장치 연결을 확인했으며, 기존 EL9 테스트 클러스터에서는 Mold UI의 mdev 및 물리 GPU 작업을 검증했다. |

- 테스트 호스트의 기존 드라이버는 580.159.01이었다. 호스트 재부팅 검증에서는 선택한 PF의 VF 16개가 먼저 준비됐으며, 영구 mdev 네 개가 같은 UUID로 복원됐다. 상세 부팅 순서는 [구현 계획](implementation-plan.ko.md)과 #2066의 PR 검증 기록을 참조한다.
- 사용 중인 vGPU는 UI에서 제거 버튼이 비활성화됐고, VM 정지 후에도 할당을 유지했다. 동일 요청 ID의 동시 제출 중 한 건이 장치를 만들고 다른 요청은 잠금 오류로 종료됐다. 완료 결과를 놓친 상황에서 같은 ID로 재요청했을 때 성공했으며 추가 장치가 생기지 않았다. 예약 장치에 대한 직접 제거는 거부됐고, 미할당 테스트 장치는 Mold에서 제거했다. 용량 초과 요청은 별도 장치를 남기지 않았다.
- 인수 과정의 테스트 오퍼링과 VM만 사용했다. 운영 이미지에는 손대지 않았으며, 게스트 드라이버가 준비된 별도 이미지의 복사본을 정지된 테스트 루트 볼륨에 적용했다. 관리 서버와 KVM 에이전트는 이 Epic에 필요한 산출물만 반영했다.

- 벤더별 VFIO 드라이버가 실제로 반환한 `ID : 이름` 형식을 처리하도록 프로필 파싱을 보완했다. 장치 프로필을 설정하기 전의 VF는 할당 가능한 장치로 표시하지 않는다. KVM 에이전트 패키지에 `pciutils`와 `xmlstarlet` 요구사항을 명시했고, 검색 도구가 없으면 누락된 도구를 알리고 검색을 실패로 반환한다. 실행 중 OS에서 커널을 바꾼 첫 시험은 `RmInitAdapter failed`로 끝났고 iDRAC에서 전원을 끈 후 다시 켠 1회 부팅에서 검증을 마쳤다.

## 5. vGPU 라이브 이관

검증된 KVM 클러스터에서는 **구성**에서 클러스터 범위의 `gpu.kvm.live.migration.enabled`를 활성화한다. 실행 중인 VM에서 **작업 → 다른 호스트로 마이그레이션**을 열어 후보를 확인한다. 공유 스토리지의 KVM 장치 중 원본과 대상의 mdev 프로필, PCI 하드웨어, ECC, 드라이버, 커널, libvirt·QEMU 및 GPU 연결 구성이 일치하는 경우 후보가 표시된다. 전체 PCI 패스스루나 확인할 수 없는 조합은 VM을 정지하고 이관한다.

클러스터 설정의 기본값은 비활성이다. 활성화하려면 대표 워크로드로 호스트의 이관 수렴과 허용 중지 시간을 먼저 검증한다. 테스트 클러스터에서는 현장 설정을 사용해 양방향 이관을 완료했다. 일시 중지 정책을 해제한 별도 재시도에서는 메모리 전송 뒤에도 이관이 수렴하지 않아 종료했다. 제품의 에이전트 기본값은 기존 그대로 적용한다.

이관 후 Mold에서 대상 vGPU가 해당 VM에 할당되고 원본 vGPU가 반환됐는지 확인한다. libvirt의 대상 mdev UUID, 게스트 PCI 주소와 게스트 부팅 ID도 대조한다. 이관 결과가 불명확할 때는 양쪽 libvirt 상태를 확인할 때까지 GPU 할당을 유지한다. 게스트 드라이버 및 라이선스는 #2075의 최종 검증에서 확인한다.
