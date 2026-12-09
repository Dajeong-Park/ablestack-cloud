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

# FT 장애 보호 VM의 계획 종료와 재배치

[Cloud Epic #2126](https://github.com/ablecloud-team/ablestack-cloud/issues/2126)

## 적용 범위

Mold 관리형 KVM X-COLO FT의 원본과 보조, 승격 후 서비스 중인 보조를 대상으로
한다. 원본과 보조라는 배치 역할을 현재 서비스를 제공하는 활성 측과 구분한다.
Cloud는 운영 정책과 작업을 관리하며, QEMU Tools는 libvirt·QMP 관측과 복제,
펜싱 증거를 제공한다.

## 확인한 동작

Cloud `7279cb8a591`와 QEMU Tools `439065394`의 소스를 기준으로 확인했다.
KVM 종료 훅의 기존 단위 테스트 4건을 실행했다. 실제 호스트나 VM을 종료하거나
이동하지 않았다.

### VM 종료

- 일반 VM 종료 API는 접근 권한, DR 작업 제한, Fast Clone 제한을 확인한 후
  일반 정지 또는 강제 정지를 요청한다. FT 등록 원본 또는 보조라는 이유로
  차단하지 않으며, 보호 작업의 의도를 기록하지 않는다.
- 원본 호스트가 정상일 때 QEMU Tools는 libvirt가 보고한 `shutdown`,
  `destroyed`, `migrated` 등을 `expected_stop`으로 해석한다. Cloud의 VM 단위
  자동 승격에는 `qemu_crashed`와 동일 보호 세대의 VM 펜싱 증거가 필요하다.
  원본을 정상 종료하는 작업은 보조로 서비스를 인계하는 동작을 포함하지 않는다.
- 원본이 활성인 동안 보조가 내려가면 전송 상태가 손실 또는 피어 불가로
  처리될 수 있다. 원본에서 보호 상태와 게스트 서비스를 각각 확인해야 한다.
  자동 재보호는 피어 도달 여부와 재시도 조건에 따르며 보조의 계획 재기동을
  보장하지 않는다. 이미 승격된 보조가 종료되면 원본으로 자동 복귀하지 않는다.
- FT 일시 중지는 관리 상태를 `paused`로 설정한다. 종료 순서를 조율하거나
  활성 권위를 이전하는 작업에는 별도의 절차가 필요하다.

[Cloud VM 종료](https://github.com/ablecloud-team/ablestack-cloud/blob/7279cb8a591b50bfd839cf896215a11fbe14539b/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L6694-L6731)
· [호스트의 종료 관측과 펜스](https://github.com/ablecloud-team/ablestack-qemu-exec-tools/blob/439065394069e7e63fe3a4e1b5067dabb4ecd9b2/lib/ftctl/xcolo_incident.py#L105-L138)
· [FT 전송 손실 처리](https://github.com/ablecloud-team/ablestack-qemu-exec-tools/blob/439065394069e7e63fe3a4e1b5067dabb4ecd9b2/lib/ftctl/orchestrator.sh#L87-L155)

### 호스트 유지보수와 재기동

- 일반 호스트 유지보수는 호스트 인벤토리를 기준으로 가용 호스트에 VM 이동을
  예약하거나, 조건에 따라 VM을 종료한다. 로컬 스토리지 전략과 가용 호스트
  조건에 따라 작업을 거절할 수 있다. 순차 유지보수도 이 계획을 호출한다.
  FT 쌍을 먼저 안전하게 정리하고 작업 뒤 재보호하는 단계는 없다.
- 원본 호스트가 내려가면 장애 감시는 새로운 IPMI Off 확인과 보조의 등록
  위치·보호 세대·준비 상태를 확인한 뒤 승격을 시도한다. 짧은 재기동이나
  원본과 보조가 모두 내려간 경우에 서비스 인계가 보장되지 않는다.
- 일반 OOBM 전원 작업은 BMC에 작업을 전달한다. 이 경로에서 FT 쌍의 계획
  전환·재보호를 실행하지 않는다. 기존 FT 수명주기 제어는 Cloud HA의 중복
  재기동 요청을 막지만, 일반 유지보수 작업을 FT 정책으로 처리하지 않는다.

[호스트 유지보수의 이동과 종료 예약](https://github.com/ablecloud-team/ablestack-cloud/blob/7279cb8a591b50bfd839cf896215a11fbe14539b/server/src/main/java/com/cloud/resource/ResourceManagerImpl.java#L1504-L1577)
· [원본 호스트 장애의 승격 조건](https://github.com/ablecloud-team/ablestack-cloud/blob/7279cb8a591b50bfd839cf896215a11fbe14539b/plugins/integrations/ftctl-service/src/main/java/com/cloud/ftctl/FtctlServiceImpl.java#L3400-L3467)

### 라이브 마이그레이션

- 일반 호스트 및 스토리지 포함 이동은 FT 쌍의 원본·보조와 현재 활성 측을
  확인해 제한하거나, COLO 구성을 재배치하는 절차가 없다. 기존 상태·권한·
  스토리지·장치 조건에 따라 시도되거나 거절될 수 있다.
- 일반 이동 성공만으로 등록 호스트·보조 피어, 복제 볼륨, 전송 포트 및
  펜싱 증거가 이관됐다고 판단할 수 없다. Cloud 자동 승격은 등록 피어와
  보조 VM의 실행 호스트가 일치해야 진행한다.

[일반 라이브 마이그레이션](https://github.com/ablecloud-team/ablestack-cloud/blob/7279cb8a591b50bfd839cf896215a11fbe14539b/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L9400-L9481)
· [스토리지 포함 이동](https://github.com/ablecloud-team/ablestack-cloud/blob/7279cb8a591b50bfd839cf896215a11fbe14539b/server/src/main/java/com/cloud/vm/UserVmManagerImpl.java#L10241-L10318)

## 현행 운영 절차

정상적인 종료나 이동이 필요하면 활성 측을 먼저 확인한다. 보조가 활성인
경우 페일백으로 원본에 실행 권위를 반환한다. 원본이 실행 중이고 전환과
펜싱 상태가 정상화되면 정상 보호 해제를 완료한다. 일반 종료, 호스트 유지보수
또는 환경이 지원하는 일반 이동을 진행한 뒤, 대상 위치에서 다시 등록하여
`colo_running`, `mirroring`, 활성 측을 확인한다. 필요한 경우 서비스 중단
시간을 계획한다.

## 구현 순서

1. **Cloud 작업 제어**. 보호 레코드로 양쪽 VM과 등록 호스트·현재 호스트를
   찾는다. 정상·강제 종료, 재기동, 호스트 이동, 스토리지 포함 이동, 일반·
   순차 유지보수, OOBM 전원 작업을 점검한다. 지원되는 전용 경로가 준비되기
   전에는 실행 전 차단하고, 보호 탭과 작업 대화상자에 영향을 받는 보호
   쌍과 가능한 조치를 표시한다. 작업 실행 시에도 다시 검증한다.
2. **Cloud와 QEMU Tools의 작업 계약**. 작업 ID, 보호 세대, 양쪽 VM과 호스트
   식별자, 작업 의도, 종료·펜싱·복제 증거를 연결한다. 운영자 작업을 같은
   보호 쌍에서 직렬화한다. 내부 FT 작업만 해당 조작을 실행할 수 있게 하며
   권위나 실행 결과가 불확실하면 자동 승격과 기동을 보류한다. 유효한 실제
   장애를 다시 처리할 수 있도록 만료·취소·실패 상태를 둔다.
3. **계획 종료와 호스트 유지보수**. 서비스 종료와 서비스 전환을 구분한다.
   보조 호스트 작업은 현재 활성 VM을 보호하면서 복제 저하와 재동기화 과정을
   표시한다. 활성 호스트 작업은 사전 검증, 계획 전환, 재기동, 재보호를
   순서대로 진행한다. 여러 호스트의 순차 작업은 보호를 복구한 뒤 다음
   호스트로 넘어간다. 두 보호 호스트가 함께 중단되는 작업에는 계획된
   서비스 중단과 재기동 후 활성 측 확인 절차를 적용한다.
4. **FT 재배치**. 제3 호스트와 목표 스토리지에서 보조를 준비하거나 명시적
   중단을 요구한다. 계획 전환과 새 보호 세대를 연결하고 호스트·피어·볼륨·
   전송 포트·펜싱 대상이 같은 작업에 속하는지 검증한다. 복제 상태를 확인하기
   전에는 기존 권위와 복구 경로를 유지한다.

## 검증 계획

- 원본 활성과 보조 활성 상태에서 정상·강제 종료, 재기동, 일반 이동,
  스토리지 포함 이동을 UI, API, 내부 예약 작업으로 각각 확인한다.
- 원본과 보조의 단독 재기동, 3호스트 순차 재기동, 대체 보조 호스트 부족,
  양쪽 호스트 계획 중단과 복구를 검증한다. 각 단계에서 서비스 도달성과
  단일 활성 측, 펜스, 미러링 상태를 확인한다.
- 동일 쌍의 요청 경합과 중복 제출, 관리 서버 재시작, 응답 유실, 호스트 단절,
  구버전 혼용, 중간 실패와 재시도를 포함한다. 일반 파일 쓰기와 해시로
  데이터 보존을 확인한다.
- Ubuntu·Rocky·Windows, BIOS·EFI Non Secure Boot와 로컬·GFS2·RBD의 기존 지원
  경로를 적용한다. 실제 호스트 장애, QEMU 비정상 종료, 게스트 복구, 페일백,
  재보호, 정상 보호 해제를 회귀 검증한다.
