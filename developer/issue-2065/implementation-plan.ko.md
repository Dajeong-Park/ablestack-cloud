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

## 순서와 작업 지점

| 순서 | 하위 이슈 | 선행 조건 | 시작점 |
| --- | --- | --- | --- |
| 1 · P0 | [#2066 호스트 준비와 SR-IOV 초기화·복구](https://github.com/ablecloud-team/ablestack-cloud/issues/2066) | 독립 착수 | 호스트 기능 감지, KVM 에이전트, 드라이버·부팅 순서 |
| 2 · P0 | [#2067 검색과 인벤토리 정합성](https://github.com/ablecloud-team/ablestack-cloud/issues/2067) | 독립 착수 | `gpudiscovery.sh`, GPU 통계 응답, `ResourceManagerImpl`, `GpuServiceImpl` |
| 3 · P1 | [#2068 장치 생성·제거 에이전트와 API](https://github.com/ablecloud-team/ablestack-cloud/issues/2068) | #2066, #2067 | GPU 관리자 명령, KVM 에이전트 wrapper, `GpuServiceImpl`, `GpuDeviceDaoImpl` |
| 4 · P1 | [#2069 호스트 GPU 화면과 운영 절차](https://github.com/ablecloud-team/ablestack-cloud/issues/2069) | #2068 | `GPUTab.vue`, `GPUDevicesTab.vue`, `GPUSummaryTab.vue`, 컴퓨트 오퍼링 폼 |
| 5 · P1 | [#2070 GPU/vGPU 실장비 인수 검증과 운영 문서](https://github.com/ablecloud-team/ablestack-cloud/issues/2070) | #2069 | 드라이버 설치부터 검색, UI 생성, VM 배포, 게스트 드라이버·CUDA·라이선스, 반환과 재부팅 복구 |
| 6 · P2 | [#2071 Mold vGPU 라이브 마이그레이션](https://github.com/ablecloud-team/ablestack-cloud/issues/2071) | #2070 | 호스트 후보 검사, `UserVmManagerImpl`, `VirtualMachineManagerImpl`, `LibvirtMigrateCommandWrapper` |

## 검증 기준

- 호스트와 관리 서버에서 검색 성공·부분 응답·실패를 구별하고 새 상태를 원본 장치 및 VM 할당과 대조한다. 생성·제거는 정상·동시 요청·타임아웃·부분 실패를 확인한다.
- UI와 API 결과를 같은 장치 UUID 또는 PCI 주소로 호스트·libvirt·게스트 기록과 연결한다. 기존 환경에서 영향을 받지 않아야 할 자원은 전후 목록으로 확인한다.
- 라이브 이관은 장치 상태 이관이 가능한 조합에만 제공한다. 대상 장치 예약, GPU 외 hostdev 보존, 양방향 CUDA 작업 지속, 취소·응답 유실 후 양쪽 상태 재확인을 검사한다. A100 전체 PCI 패스스루는 libvirt 거부가 실장비에서 확인됐다.
- libvirt 단독으로 `GRID A100-10C`의 양방향 이관 및 CUDA 메모리 상태 유지가 확인됐다. 이 근거는 Epic 본문에 있다. Mold에서는 호환성 판정, 이관 작업 상태·예약 처리와 라이선스 적용 워크로드를 별도로 검증한다.

준비 시점의 기준 브랜치는 `ablestack-europa`, 기준 커밋은 `fb0a46230db55e5c0660c5d975b9ee4597e90122`다.
