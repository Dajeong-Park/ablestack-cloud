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

# 이관 원본 Credential 관리

[Upstream 이슈 #2022](https://github.com/ablecloud-team/ablestack-cloud/issues/2022)

## 목표

**도구 → 인스턴스-볼륨 가져오기**에서 VMware vCenter, Nutanix Prism, 원격 KVM 호스트의 접속 정보를 미리 등록합니다. 이관 관리자는 등록된 Credential을 마법사에서 골라 원본 VM을 조회하고 이관합니다. 공통 작업 목록과 가상머신 표준 브레드크럼은 #2021을 기준으로 합니다.

## 화면 설계

1. 브레드크럼 오른쪽 기존 **인스턴스 관리 해제·지정** 뒤, **고급 검색 필터** 앞에 원형 아이콘 버튼 **원본 측 Credential 관리**를 둡니다. 아이콘에 툴팁과 접근성 이름을 붙입니다. 기존 기본 버튼과 검색 입력의 위치를 유지하고 데스크톱에서 도구 모음을 한 줄에 표시합니다.
2. 아이콘을 누르면 **원본 측 Credential 관리** 대화상자가 열립니다. 상단에서 이름·주소 검색, 유형 필터, **Credential 등록**을 사용합니다. 목록은 이름, 유형, 주소, 사용 상태, 최근 연결 확인을 표시합니다. 각 행의 마지막 **작업** 열에서 드롭다운을 열면 연결 확인, 편집, 비활성화·활성화, 삭제를 실행할 수 있습니다. 메뉴를 연 행이 작업의 대상입니다. 삭제 확인에는 대상 이름을 표시합니다.
3. **Credential 등록**은 두 번째 대화상자를 엽니다. 원본 유형과 연결 정보를 입력하고 **연결 확인**으로 인증과 원본 인벤토리 접근을 확인한 다음 등록합니다. 등록·수정·취소 후에는 관리 대화상자로 돌아가며 검색·필터·스크롤을 유지합니다. 새 Credential이 필터에 포함되면 해당 행을 선택합니다.
4. VMware·Nutanix·원격 KVM 마법사의 원본 연결 단계에서 유형에 맞는 활성 Credential을 선택합니다. 선택 직후 주소와 연결 상태를 표시하고 **원본 가상머신 조회**를 누를 때 목록을 한 번 조회합니다. 변경하면 이전 후보·VM 선택·연결 결과를 지우고, 이전 비동기 응답은 무시합니다. 해당 Credential이 없으면 같은 등록 양식을 열고 등록 후 마법사로 돌아와 선택합니다.
5. 라이트·다크 모드에서 기존 `MoldDialog`, `MoldListTable`, 페이지네이션과 테마 토큰을 재사용합니다. 상위 대화상자의 폼 입력과 단축키는 하위 대화상자가 닫힐 때 복원합니다. 좁은 화면에서는 검색과 목록만 필요한 방향으로 스크롤합니다.

| 등록 유형 | 입력 및 확인 |
| --- | --- |
| VMware vCenter | 표시 이름, vCenter HTTPS 주소, 사용자, 암호, 인증서 신뢰 설정. 데이터센터는 선택 기본값으로 제공하고 원본 조회 시 필요하면 고릅니다. 기존 Mold 등록 vCenter는 참조 방식으로 선택할 수 있습니다. |
| Nutanix Prism | 표시 이름, Prism Central 또는 Element HTTPS 주소, 사용자, 암호, 인증서 신뢰 설정. 연결 확인에서 노출된 API·기능을 검증하고 현재 Mold N2K가 지원하는 실행 계약과 맞는 경우에 이관할 수 있습니다. |
| 원격 KVM | 표시 이름, 호스트, SSH 포트, 사용자, SSH 암호, 선택 사항인 SSH 호스트 키 SHA-256 지문. 연결 확인에서 기존 libvirt 이관 경로의 인벤토리 접근도 확인합니다. |

VMware와 Nutanix의 TLS 설정은 시스템 신뢰 저장소, 승인된 원본 CA(PEM), TLS 인증서 검증 안 함을 제공합니다. 시스템 신뢰 저장소가 기본값입니다. 검증 안 함을 선택하면 HTTPS는 사용하며 인증서 신뢰와 이름 검사를 생략합니다. KVM의 호스트 키 지문을 비우면 SSH 사용자 인증과 libvirt 접근 확인은 수행하며 등록 값에 대한 호스트 키 비교를 생략합니다.

Mold 호스트의 비관리 VM, 로컬·공유 이미지, 데이터 볼륨에는 Credential 선택 단계를 추가하지 않습니다. VM 내부 게스트 인증은 기존 게스트 단계에서 별도로 받습니다.

## API·저장·작업 수명주기

- Cloud에 원본 프로필과 암호화된 인증정보 버전을 저장합니다. 초기 범위는 Mold 인스턴스 단위의 관리자 관리입니다. 목록·등록·편집·활성화·삭제·연결 확인·이관 사용의 권한을 API에서 검증하고, 현재 이관 권한과 허용 원본 범위를 함께 확인합니다. 조회·이벤트·작업 목록은 표시 메타데이터만 반환합니다.
- 기존 DB 암호화 및 비밀 필드 마스킹을 재사용합니다. 비밀은 POST 본문으로 입력받으며 저장 후 UI, URL, 브라우저 저장소, 일반 로그·비동기 작업 인자에서 평문으로 조회되지 않습니다. 편집에서는 기존 암호를 표시하지 않고 새 값을 입력한 경우만 교체합니다. 연결 확인은 선택된 원본과 해당 커넥터의 인증·읽기만 수행하고 TLS/SSH 신뢰 검증, 시간 제한, 요청 변경 시 확인 결과 무효화를 적용합니다.
- `listVmsForImport`, Nutanix 사전 검사, V2K/N2K 실행, 원격 KVM `importVm`에는 선택한 `sourcecredentialid`를 받을 공통 서버 해석 경로를 추가합니다. 서버에서 유형, 권한, 활성 상태, 버전을 재검증하고 선택 프로필과 주소·인증을 동시에 덮어쓰는 요청을 거부합니다. 기존 인라인 인증 및 `existingvcenterid` API 호출은 호환성을 유지합니다. 현재 작업별로 저장된 인증정보를 자동으로 공용 목록으로 옮기지 않습니다.
- 새 실행은 선택 버전을 작업에 고정합니다. V2K/N2K의 기존 작업별 암호화 인증정보는 2단계·재개·기존 이력 호환에 사용합니다. 프로필을 편집하거나 비활성화해도 진행 중인 실행이 다른 주소나 인증정보로 바뀌지 않습니다. 잠금·작업 참조를 확인해 대기·전환 대기·재개 가능 작업이 쓰는 프로필의 삭제를 막습니다. 원본에서 이전 암호를 폐기한 경우에는 같은 원본에 대해 검증한 새 Credential을 운영자가 명시적으로 선택해 재개하도록 합니다. 작업의 인증정보 지우기와 공용 프로필 삭제는 독립 동작으로 처리합니다.
- 구현 순서는 Cloud 스키마·권한·인증서비스, 기존 이관 API 연결, 등록·선택 UI, 31·32 통합 검증입니다. 기존 Agent/이관 엔진 접점은 재사용하며, 신뢰 확인에 필요한 계약 차이가 있으면 대상 모듈을 확인해 변경 범위를 확정합니다.

## 완료 기준

- 라이트·다크 모드에서 마지막 열의 드롭다운을 확인합니다. 한 행을 선택한 채 다른 행의 메뉴를 열어 연결 확인, 편집, 비활성화·활성화, 삭제가 메뉴를 연 행에만 적용되는지 확인합니다.
- 31·32번에서 세 원본 유형 등록, 연결 확인, 편집과 암호 교체, 비활성화·활성화·삭제, 실패 재시도와 권한 거부를 확인합니다. V2K·N2K는 1단계, 전환 대기, 2단계, 재개에서 원본 사용을 확인하고 원격 KVM은 기존 TLS 이관과 대상 등록까지 확인합니다.
- 사용 중 수정·삭제, 만료되거나 잘못된 암호, 신뢰 불일치, 서버 재기동 및 동시 요청을 검증합니다. 원본 프로필을 바꾼 뒤 다른 원본의 후보와 예전 응답이 섞이지 않아야 합니다.
- 관리 대화상자와 등록 대화상자의 포커스 복귀, 빈 목록, 좁은 화면, 라이트·다크, 브레드크럼과 검색 정렬을 확인합니다. 관리 대화상자 열기·닫기에는 공통 작업 조회가 추가되지 않고, 원본 조회 버튼 한 번당 후보 조회가 한 번입니다.
- 기존 직접 입력 API·기등록 vCenter·Mold/스토리지 로컬 경로에 대해 비회귀를 확인합니다. 비밀이 API 응답·이벤트·작업 이력에 나타나지 않는지 점검합니다.

상위 Epic #2012 · 기준 화면 #2021 · Cloud PR #2013

## 연결 계약과 구현 지점

| 영역 | 변경 지점 |
| --- | --- |
| 목록과 대화상자 | `InstanceVolumeImport.vue`에서 관리 진입점과 권한을 정의합니다. 목록과 등록·편집은 각각 재사용 가능한 대화상자로 구성합니다. |
| 원본 선택 | `ManageInstances.vue`와 `ImportUnmanagedInstance.vue`에서 선택 ID를 인벤토리 확인과 이관 요청까지 전달합니다. 새 프로필을 저장하면 선택 목록만 갱신합니다. |
| 원본 프로필과 암호화 | 프로필에는 표시 이름, 원본 유형·주소, 활성 여부, 접근 정책, 최근 확인 결과와 현재 버전을 둡니다. 별도 암호화 버전에는 연결에 필요한 암호, 신뢰 설정을 보관합니다. 사용 중인 버전은 참조를 해제할 때까지 보존하고, 참조가 없는 이전 버전은 정리합니다. |
| 작업 실행 | 서버가 요청 제출 시점의 권한, 원본 유형, 작업 단계에 대해 프로필을 확인합니다. Agent로 넘어가는 연결 값은 기존 커넥터에 전달합니다. 후보 조회 결과는 프로필 버전과 대상 범위에 연결하고, 제출 시 범위와 후보를 다시 확인합니다. |
| 오류와 감사 | 상태는 활성/비활성과 마지막 연결 확인 결과를 개별로 표시합니다. 인증·인증서·호스트 키·지원 API 실패를 구분하고 프로필 변경 이력에는 비밀을 제외한 행위자, 시각, 프로필 ID, 대상 버전과 결과를 기록합니다. |

## 목업

기존 Mold Vue·Ant Design Vue 컴포넌트와 테마로 구성했습니다. [오프라인 클릭 목업 ZIP](assets/issue-2022/mold-source-credential-mockup.zip)을 압축 해제한 뒤 `index.html`을 열면 테마를 바꾸고 등록·수정·비활성화·삭제·마법사 내 Credential 선택을 체험할 수 있습니다. 연결 확인과 원본 인벤토리는 샘플 데이터입니다.

| 화면 | 라이트 | 다크 |
| --- | --- | --- |
| 브레드크럼 | [라이트](assets/issue-2022/light-toolbar.png) | [다크](assets/issue-2022/dark-toolbar.png) |
| Credential 관리 목록 | [라이트](assets/issue-2022/light-manage.png) | [다크](assets/issue-2022/dark-manage.png) |
| VMware 등록 | [라이트](assets/issue-2022/light-register-vmware.png) | [다크](assets/issue-2022/dark-register-vmware.png) |
| Nutanix 등록 | [라이트](assets/issue-2022/light-register-nutanix.png) | [다크](assets/issue-2022/dark-register-nutanix.png) |
| 원격 KVM 등록 | [라이트](assets/issue-2022/light-register-kvm.png) | [다크](assets/issue-2022/dark-register-kvm.png) |
| VMware 마법사 | [라이트](assets/issue-2022/light-wizard-vmware.png) | [다크](assets/issue-2022/dark-wizard-vmware.png) |
| Nutanix 마법사 | [라이트](assets/issue-2022/light-wizard-nutanix.png) | [다크](assets/issue-2022/dark-wizard-nutanix.png) |
| 원격 KVM 마법사 | [라이트](assets/issue-2022/light-wizard-kvm.png) | [다크](assets/issue-2022/dark-wizard-kvm.png) |

로컬 Chromium 1,440·1,366·1,024·390px에서 화면을 검토했습니다. 데스크톱 액션·검색 한 줄, 모바일 가로 넘침, 두 테마의 유형별 등록 및 마법사 선택, 등록 후 목록·마법사 복귀를 확인했습니다.
