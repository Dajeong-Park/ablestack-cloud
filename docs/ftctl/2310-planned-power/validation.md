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

# FT 전원 관리 실증 화면

Mold 가상머신 메뉴에서 1920×1080으로 촬영한 화면이다. 자원 식별자와 내부 IP 노출을 줄이기 위해 관련 영역을 원본 배율로 발췌했다. 각 그림을 선택하면 크게 볼 수 있다.

## 전원 관리 대화상자

- 실행 중인 원본에서는 미선택, 구성 유지, 계획 전환, 보호 해제 선택을 바꿔도 창의 위치와 크기가 같다. 양쪽 테마에서 좌측 상단은 (600, 347), 크기는 720×386px이다. 실행 버튼은 (1051, 684)에서 240×32px을 유지했다.
- 이미 정지된 원본에서는 정지 방식을 다시 묻지 않는다. 별도 시작 화면은 720×278px이다. 확인된 계획 정지에서만 원본 시작과 기존 복제본 재동기화를 제공한다.
- 강제 정지는 동의 및 요청 조건과 호스트 처리 분기를 모듈에서 점검했다. 실제 게스트 강제 종료와 보조 자원 삭제는 실행하지 않았다.

## 정지 방식과 재기동

| 구분 | 라이트 | 다크 |
| --- | --- | --- |
| 선택 전 | ![선택 전 light](validation/empty-light.png) | ![선택 전 dark](validation/empty-dark.png) |
| 보호 구성 유지 후 정지 | ![보호 구성 유지 후 정지 light](validation/stop-light.png) | ![보호 구성 유지 후 정지 dark](validation/stop-dark.png) |
| 피어로 계획 전환 | ![피어로 계획 전환 light](validation/switch-light.png) | ![피어로 계획 전환 dark](validation/switch-dark.png) |
| 보호 해제 후 정지 및 삭제 대상 확인 | ![보호 해제 후 정지 및 삭제 대상 확인 light](validation/release-light.png) | ![보호 해제 후 정지 및 삭제 대상 확인 dark](validation/release-dark.png) |
| 시작 및 재보호 | ![시작 및 재보호 light](validation/start-light.png) | ![시작 및 재보호 dark](validation/start-dark.png) |

## 가상머신 상세 탭

| 구분 | 라이트 | 다크 |
| --- | --- | --- |
| 변경 전 기본 화면 | ![변경 전 기본 화면 light](validation/before-light.png) | ![변경 전 기본 화면 dark](validation/before-dark.png) |
| FT 보호 원본 | ![FT 보호 원본 light](validation/primary-light.png) | ![FT 보호 원본 dark](validation/primary-dark.png) |
| FT 복제본 | ![FT 복제본 light](validation/replica-light.png) | ![FT 복제본 dark](validation/replica-dark.png) |
| 계획 정지된 원본 | ![계획 정지된 원본 light](validation/stopped-light.png) | ![계획 정지된 원본 dark](validation/stopped-dark.png) |

## 장애보호 탭

| 구분 | 라이트 | 다크 |
| --- | --- | --- |
| 양쪽 정지 확인 | ![양쪽 정지 확인 light](validation/stopped-ft-light.png) | ![양쪽 정지 확인 dark](validation/stopped-ft-dark.png) |
| 재보호 및 게스트 응답 확인 | ![재보호 및 게스트 응답 확인 light](validation/mirror-light.png) | ![재보호 및 게스트 응답 확인 dark](validation/mirror-dark.png) |

## 기타 확인 화면

![작업 진행 중](validation/pending-dark.png)

![NIC 탭에서 리본 미표시](validation/nic-dark.png)
