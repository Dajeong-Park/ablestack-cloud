<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements. See the NOTICE file
distributed with this work for additional information
regarding copyright ownership. The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License. You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied. See the License for the
specific language governing permissions and limitations
under the License.
-->

# Mold 가상머신 FT 검증 계획

[Mold Epic #2104](https://github.com/ablecloud-team/ablestack-cloud/issues/2104) · [QEMU Tools Epic #117](https://github.com/ablecloud-team/ablestack-qemu-exec-tools/issues/117)

## 환경과 시험 자원

대상 존에서 `사용자 VM에 로컬 스토리지 사용`을 켜고 `listZones.localstorageenabled=true`를 확인한다. 서로 다른 두 KVM 호스트에 전용 `HOST` 범위 Filesystem 풀을 준비한다. VM 생성 마법사에서 로컬 컴퓨트 오퍼링과 루트 풀을 선택하고, VM 및 볼륨 조회 결과로 실제 원본 호스트와 스토리지를 확인한다.

| 게스트 | 원본 로컬 → 피어 로컬 | 원본 로컬 → 공유 파일 | 원본 로컬 → 공유 RBD |
| --- | --- | --- | --- |
| Rocky Linux 9.8·10 | 1차 | 1차 | 1차, librbd 조건 확인 |
| Ubuntu 24.04 | 2차 | 2차 | Rocky 통과 후 |
| Windows 10 | 2차 | 2차 | Rocky 통과 후 |
| Windows Server 2022·Windows 11 | 미디어·호환성 확인 후 | 미디어·호환성 확인 후 | 미디어·호환성 및 Rocky 통과 후 |

## UI 수명주기

1. 가상머신 추가에서 템플릿 또는 ISO, 일반 CPU 오퍼링과 원본 로컬 풀, 고급 설정의 `FT 호환성 (pc-i440fx-9.2)`을 선택한다. VM이 실제로 부팅되고 로컬 루트·데이터 볼륨을 사용해야 다음 단계로 진행한다.
2. 원본 VM 상세 `장애보호 → 보호 설정 → FT`에서 피어와 대상 풀을 선택한다. 등록 작업 접수, 보조 VM·볼륨 생성, `colo_running/mirroring/primary`를 각각 기록한다.
3. UI에서 수동 페일오버와 펜스 확인으로 단일 보조 활성 상태를 확인한다. 전송 상태 `colo_failover`에서 펜스 해제와 페일백이 순서대로 가능해야 한다. Cloud가 에이전트에 FT 전용 `FAILBACK`을 보내는지 확인하고, 원본 재활성화와 보호 정상화를 검증한다.
4. UI 정상 보호 해제 후 보조 자원, 보호 정보·디스크 매핑과 기존 HA 설정을 확인한다.
5. QEMU Tools Epic의 전용 장애 시험 환경에서 원본 호스트 장애 시 자동 승격 여부를 대조한다. UI와 API, FTCTL·libvirt 로그와 게스트 heartbeat를 같은 시간대로 수집한다.

## 검증 환경 선행 조건

2026-12-03에 존의 사용자 VM 로컬 스토리지 허용과 두 호스트 범위 Filesystem 풀의 `Up` 상태를 확인했다. 세 테스트 호스트의 기본 QEMU 9.1.0은 `pc-i440fx-9.2`와 COLO QMP 명령을 제공하지 않았다. FTCTL 0.9.5와 타이머 비활성도 확인했다. 테스트 호스트 전체 장애는 기존 가상머신을 실행 중인 환경에서 보류한다.

## 2026-12-03 UI 결과

- `gpu-zone`의 사용자 VM 로컬 스토리지 허용을 켰다. 두 호스트에 전용 로컬 풀과 2 vCPU·4 GiB 로컬 오퍼링을 준비했다.
- 실제 VM 생성 화면으로 `ft-lab-2104-rocky-local`을 생성했다. Cloud에서 `pc-i440fx-9.2`, 로컬 루트 풀, `장애보호` 탭 노출을 확인했다.
- UI 시작 작업 중 호스트 에이전트가 `LibvirtVMDef$GuestDef.getGuestArch()`에서 `NoSuchMethodError`를 반환했다. VM은 `Stopped`이며 이 환경의 QEMU도 FT machine과 COLO QMP 명령을 제공하지 않는다. 보호 등록 이후 실환경 단계와 두 스토리지 조합 검증은 대기한다.
