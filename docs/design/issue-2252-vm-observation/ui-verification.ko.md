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

# 가상머신 관측 UI 기준 및 필수 검증표

[설계 본문](README.ko.md) · [기준 화면 #2256](https://github.com/ablecloud-team/ablestack-cloud/issues/2256) · [화면 승인 #2264](https://github.com/ablecloud-team/ablestack-cloud/issues/2264) · [격리 검증 #2265](https://github.com/ablecloud-team/ablestack-cloud/issues/2265)

**상태는 설계 단계입니다.** 아래는 구현 PR에서 채워야 할 검증표입니다. 모든 셀은 미검증으로 시작합니다. 실제 Mold에서 변경 전후를 검증하고 증거를 첨부해야 합니다. 화면 예시, 빌드 성공, 단위 테스트만으로는 통과 처리하지 않습니다.

## 1. 화면에 적용할 기존 기준

기준 커밋은 `93c28c5ad0f`입니다. 구현 시점에 공통 스타일이 바뀌었다면 최신 기준 커밋과 변경된 공통 컴포넌트를 함께 기록합니다. 이 문서의 소스 경로는 저장소 루트 기준입니다.

| 적용 위치 | 재사용 대상 | 검증 사항 |
| --- | --- | --- |
| 테마 | `ui/src/App.vue`, `ui/src/utils/themeController.js`, `ui/src/style/theme/tokens.less` | 사용자 설정과 시스템 모드 전환을 따릅니다. 별도 테마, 복제된 색상표, 개별 컴포넌트의 고정 색을 금지합니다. |
| 상태와 알림 | `ui/src/style/components/view/list-status.css`, `ui/src/style/theme/feedback.less`, 기존 Ant Design Vue 배지와 경고 | 점·아이콘·문구 크기 및 간격을 일치시킵니다. 색 이외에 명칭과 사유를 함께 제공합니다. |
| 가상머신 목록 | `ui/src/config/section/compute.js`, `ListView`, `ListResourceTable`, `ListColumnPicker`, `MoldListPagination` | 선택 열을 사용합니다. 기존 헤더, 도구 모음, 선택 수, 페이지네이션과 스크롤 구조를 유지합니다. |
| 상세 | `ui/src/views/compute/InstanceTab.vue`, `DetailsTab`, `ui/src/style/components/view/mold-workspace.css` | 상세 상단의 기존 알림 배치를 따릅니다. 별도 카드 묶음이나 같은 내용을 반복하는 추가 탭을 만들지 않습니다. |
| 확인과 인계 | `StatsTab`, `EventsTab`, `AnnotationsTab`, `ActionButton` | 탭 표시와 링크 가용 여부는 기존 권한·기능 조건을 따릅니다. 새로고침이 사용자의 선택이나 작성 내용을 지우지 않아야 합니다. |
| 전원 메뉴 | `MoldDialog`, `MoldDialogActions`, `BulkActionView`, `ui/src/style/components/view/mold-dialog.less` | 기존 확인·취소 순서, 위험 동작 색상, 키보드 포커스와 닫기 동작을 유지합니다. 본문만 스크롤하고 푸터를 가리지 않습니다. |

표면은 `--ui-bg-surface`, 구분선은 `--ui-border`, 본문과 보조 문구는 `--ui-text-primary`, `--ui-text-secondary`, `--ui-text-muted`를 우선합니다. 상태는 `--ui-info-*`, `--ui-success-*`, `--ui-warning-*`, `--ui-error-*`의 배경·테두리·문자·아이콘을 조합합니다. 기존 토큰을 사용해도 실제 렌더링에서 하한에 미달하면 결함으로 남기고 공통 스타일 담당자와 조율합니다.

기존 기준은 [가상머신 스크롤 개선 #1985](https://github.com/ablecloud-team/ablestack-cloud/issues/1985), [VM 상세 갱신 검증](../vm-detail-ui-1367/validation.ko.md), [공통 UI 재사용 원칙](../cni-ui-standard-1408.ko.md)을 참고합니다. 문구는 기존 한국어·영어 리소스를 사용합니다.

## 2. 실제 화면 검증표

아래 표를 대상 화면마다 복제합니다. 두 테마를 모두 실제로 렌더링하고 각 셀에 결과와 증거 링크를 넣습니다. 브라우저, OS, 줌, 화면 배율, 빌드 SHA, 계정 역할, 언어, 자료 세트 ID를 함께 남깁니다.

| 뷰포트 | 라이트 | 다크 | 특히 확인할 항목 |
| --- | --- | --- | --- |
| 1440×900 | 미검증 | 미검증 | 기본 열 정렬, 상태 배지, 요약·작업 메뉴와 기존 간격 |
| 1280×720 | 미검증 | 미검증 | 짧은 높이에서 하단 선택 수, 페이지 이동, 모달 확인·취소 |
| 1024×768 | 미검증 | 미검증 | 툴바 줄바꿈, 긴 수치, 표 너비와 탭 오버플로 |
| 768×1024 | 미검증 | 미검증 | 상세 영역 재배치, 경고·본문 순서, 펼침 영역과 스크롤 |
| 390×844 | 미검증 | 미검증 | 작은 화면의 버튼·긴 한글·UUID 접근, 터치와 키보드 |

추가로 990·991·992px와 574·575·576·577px에서 실제 분기 전후를 비교합니다. 200% 브라우저 확대에서 본문, 컬럼 선택, 열린 메뉴와 확인 창의 핵심 정보를 다시 읽고 조작합니다. 화면 상단 및 하단 위치, 선택 행과 스크롤 위치는 변경 전후 동일 조건에서 측정합니다.

### 공통 통과 조건

- [ ] 기존 Mold의 동일한 화면과 나란히 비교합니다. 공통 컴포넌트, 간격, 폰트, 아이콘, 상태색, 팝업 및 스크롤 관례를 유지하고 하드코딩한 테마 색과 독자적인 토글을 도입하지 않습니다.
- [ ] 라이트·다크 각각 1440×900, 1280×720, 1024×768, 768×1024, 390×844에서 확인합니다. 991px, 575~576px 분기 전후 및 200% 확대에서 겹침·잘림·가려진 작업·문서 가로 스크롤이 없어야 합니다. 긴 한글, 영문, 큰 값, 자료 없음, 로딩·오류를 포함합니다.
- [ ] 두 모드에서 본문·보조 문구·배지·링크의 실제 전경/배경 대비를 확인합니다. 일반 텍스트 4.5:1, 큰 텍스트와 필수 아이콘·포커스 경계 3:1 이상을 목표 하한으로 적용합니다. 색 이외의 문구를 제공하고 키보드 조작, hover·focus·선택·비활성 상태를 대조합니다.
- [ ] 열린 화면에서 라이트 → 다크 → 라이트로 전환하고 탭·선택·스크롤·열린 창이 유지되는지 확인합니다. 기준 화면과 변경 화면의 익명화된 캡처, 대비 실측값, 뷰포트·브라우저·빌드, 실패·재검 결과를 구현 PR에 남깁니다. 증거 누락이나 미해결 UI 결함이 있으면 완료 처리하지 않습니다.

### 화면별 시나리오

| ID | 화면과 입력 | 통과 조건 |
| --- | --- | --- |
| L1 · #2259 | 목록 20행, 2개 선택, 긴 이름, 큰 값, 필터와 페이지 이동 | 표 본문만 스크롤합니다. 제목과 하단 선택 수·페이지네이션은 가려지지 않습니다. 관측 열 표시·숨김 뒤에도 전원 열·선택 상태가 유지됩니다. |
| D1 · #2260 | Running과 QMP 지연 130초, 실행 정지 0초 | 두 상태와 단위를 동시에 식별할 수 있습니다. 전원 상태가 임의로 변하지 않고 자동 조치는 없습니다. |
| D2 · #2260 | 기존 경고와 관측 경고가 동시에 표시되고 근거가 펼쳐진 상태에서 갱신 | 상단 작업과 기존 경고가 밀려 가려지지 않습니다. 중복 경고, 내용 깜빡임, 포커스 손실 및 이중 스크롤을 점검합니다. |
| D3 · #2260 | 최초 관측·실측 0·미검사·만료·403·503·타 VM의 늦은 응답 | 실측 0과 결측을 구분합니다. 같은 문맥의 임시 오류만 이전 시각을 표시합니다. 접근 거부·문맥 변경 시 기존 값과 링크가 사라집니다. |
| W1 · #2261 | 일반 VM, 워커 연동 미구성, Lease 갱신, API 단절, 보호 중, 시간 보정 | 해당 없음과 불명, 게스트 응답과 Lease 갱신을 분리합니다. 지연 쓰기나 수신만으로 정상으로 표시하지 않습니다. |
| E1 · #2262 | 이벤트·메트릭·코멘트 전환, Wall 연결 불가, 긴 사건 참조 | 기존 메뉴로 같은 VM·프로젝트를 열 수 있습니다. 외부 링크가 없어도 현재 관측 자료와 이력을 확인합니다. 코멘트 인계로 전원 작업이 생성되지 않습니다. |
| A1 · #2263 | 권한자, 조회 전용, 확인 중 권한 회수, FT·Offline·사용자 강제 옵션 제한 | 작업별 기존 권한과 서버 검사가 유지됩니다. 숨긴 메뉴·링크·이전 화면을 통해 권한이 확대되지 않습니다. |
| A2 · #2263 | 일반 정지의 시간 초과 위험, 개별·혼합 일괄 대상, 중복 클릭, 취소 | 대상·위험·강제 옵션·푸터를 읽고 조작할 수 있습니다. 확인 전 0건, 확인 후 허용 대상당 최대 1건입니다. 결과 불명에서 자동 재시도나 재기동이 없습니다. |
| T1 · #2264 | 밝기 즉시 전환 중 탭, 팝업, 툴팁, 확인 창과 비동기 응답 | 열린 구성요소에도 동일한 테마가 적용됩니다. 전환으로 API 중복 호출·진행 작업 재시작·선택 초기화가 발생하지 않습니다. |

## 3. 검증 절차 및 제출 양식

1. 기존 프로덕션 컴포넌트가 적용된 기준 커밋과 변경 커밋을 같은 익명 자료로 엽니다. 관리자·일반 사용자·조회 전용·다른 프로젝트로 전환합니다. 각 화면의 로딩·정상·빈 결과·부분 오류를 확인합니다.
2. 텍스트와 배경의 실제 합성 색으로 대비를 측정합니다. 상태 배지·회색 보조 문구·버튼·아이콘·포커스·팝업·표의 선택 행을 포함합니다. 마우스를 사용하지 않고 동일 경로를 완료할 수 있어야 합니다.
3. 화면을 스크롤하고 실제 요소 경계를 측정합니다. 문서 전체의 가로 스크롤, 잘린 메뉴, 중첩된 클릭 영역과 가려진 확인 버튼은 결함입니다. 데이터 표 내부의 의도된 가로 스크롤과 접근 가능한 말줄임은 허용합니다.
4. 실제 화면 검사에 더해 `ThemeLifecycle.spec.js`, `SharedDetailTabs.spec.js`, `detailTabData.spec.js`, `ActionButton.spec.js`, `EventSidebar.spec.js`, `BulkActionLifecycle.spec.js`의 기존 검사를 보강합니다. 정기 갱신과 테마 전환에 따른 네트워크 요청 수를 비교합니다.
5. 캡처와 로그에서 실 사용자 이름, VM 식별 정보, 인증 자료와 내부 주소를 제거합니다. 시나리오별 체크리스트를 구현 PR에 연결하고 실패한 셀은 수정 후 동일 환경에서 재실행합니다.

| 시나리오 | 테마·해상도·배율 | 측정 대상 | 대비 실측·영역 좌표 | 변경 전후 캡처 | 결과·결함·재검 |
| --- | --- | --- | --- | --- | --- |
| 작성 시 입력 | 작성 시 입력 | 작성 시 입력 | 작성 시 입력 | 링크 두 개 | 미검증 |

**승인 조건**　미검증 셀, 증거 누락, 가독성·배치·권한 관련 미해결 결함이 있으면 해당 화면과 #2264를 닫지 않습니다. #2265는 이 결과를 대조한 후 단계별 도입 여부를 결정합니다.
