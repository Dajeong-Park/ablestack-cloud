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

# Mold 한영 레이블과 글로벌 설정 표시 개선

[Cloud #2315](https://github.com/ablecloud-team/ablestack-cloud/issues/2315)의 U·G·S·V 번호를 사용한다. 기준은 Europa d648ad48af7이다. 이번 준비 단계에서는 이슈의 영문 표본과 소스를 대조했다. 실환경 재검증은 구현 후 진행한다.

## 구현 순서

1. U01~U12에서 선택 대상을 잘못 판단할 수 있는 문구를 우선 수정한다. 경보 이름과 음소거 기간의 보간 인수를 분리한다. VmDevicesTab.vue의 hostname 열과 확인 창을 함께 확인하고 공용 label.host는 다른 사용처까지 검토한다. S3 NFS 서버와 경로는 2차 스토리지 양식과 Zone 마법사에서 각각 구분한다. 최소 메모리는 MiB로 표시한다. 백업 Quiesce는 게스트 파일 시스템 동결을 뜻한다. 관리 서버의 이전 serviceip 필드, 공인·제어 IP, 브로드캐스트 URI, 평가 일시 중지와 볼륨 스냅샷도 용도별로 구분한다.
2. U13~U14에서 permission.js의 제목 생성 규칙을 TranslationMenu.vue와 공유한다. 언어 변경이 끝나면 현재 경로의 제목을 즉시 갱신한다. InfoCard.vue의 사용량과 사용률 문구는 숫자 형식을 유지하며 번역 키로 옮긴다.
3. U15~U28은 메뉴·목록·상세·경로 표시를 함께 대조한다. 웹훅, 관리 서버, OS, VM, 라우터, 네트워크, 사용량, 경보 용어를 맞춘다.
4. 아래 G01~G24를 처리한다. S001~S192는 별도 판정하고 실제 노출되는 누락만 수정한다.

## 설정별 작업표

ui/src/locales/global-settings/ko_KR.json의 1,189개 항목을 이슈 표의 영어 화면과 비교했다. 14개 키를 추가하고 8개 키의 원문 대응을 보완한다. 표시명 18개와 설명 18개가 대상이다. G23과 G24는 이 합계에서 제외한다.

| ID | 설정 키 | 번역 연결이 필요한 필드 또는 확인 사항 |
|---|---|---|
| G01 | `backup.plugin.ablestack-veeam.vm.schedule.enabled` | description |
| G02 | `backup.plugin.ablestack-veeam.vm.schedule.retry.delay` | displaytext, description |
| G03 | `backup.plugin.ablestack-veeam.vm.schedule.retry.max` | displaytext, description |
| G04 | `consoleproxy.http.port` | displaytext |
| G05 | `consoleproxy.https.port` | displaytext |
| G06 | `consoleproxy.ws.port` | displaytext |
| G07 | `consoleproxy.wss.port` | displaytext |
| G08 | `gpu.kvm.live.migration.enabled` | displaytext, description |
| G09 | `kubernetes.csi.sharedfs.approved.sources` | displaytext, description |
| G10 | `kvm.ha.activity.check.failure.threshold` | displaytext, description |
| G11 | `kvm.ha.activity.check.interval` | description |
| G12 | `kvm.ha.activity.check.success.threshold` | displaytext, description |
| G13 | `kvm.ha.degraded.max.period` | description |
| G14 | `kvm.ha.fence.power.off.confirmations` | displaytext, description |
| G15 | `kvm.ha.pcs.fence.cluster` | displaytext, description |
| G16 | `kvm.ha.pcs.fence.node.map` | displaytext, description |
| G17 | `kvm.ha.power.check.interval` | displaytext, description |
| G18 | `kvm.ha.power.check.timeout` | displaytext, description |
| G19 | `kvm.ha.power.off.check.enabled` | displaytext, description |
| G20 | `kvm.ha.power.off.confirmations` | displaytext, description |
| G21 | `kvm.ha.power.off.max.interval` | displaytext, description |
| G22 | `vm.process.tools.iso.catalog` | description |
| G23 | `s3.singleupload.max.size` | 단위·조건 대조 |
| G24 | `storage.max.volume.upload.size` | 단위·조건 대조 |

configurationLocale.js는 설정 키와 필드별로 줄바꿈과 양끝 공백을 정규화한 뒤 enSource가 일치할 때만 번역을 적용한다. 이전 원문과 번역 쌍을 유지하고 현재 원문을 추가한다. 알 수 없는 원문은 그대로 표시한다. KVM HA의 조기 감지와 펜싱 후 확인, 호환용 설정과 이관용 설정의 목적을 구분한다.

### 스토리지 경계 조건

Config.java의 설명과 번역을 함께 정정한다. DownloadMonitorImpl.getMaxVolumeSizeInBytes와 S3ImageStoreDriverImpl.getMaxSingleUploadSizeInBytes가 모두 1024³을 곱한다. 설정 키·저장값·기본값·계산 방식은 유지한다. 기존 설치에서 API가 이전 설명을 반환하는지도 확인한다.

| S3 설정 | S3TO.getSingleUpload 기준 기대값 |
|---|---|
| 음수(-2, -1) | 항상 단일 파트 |
| 0 | 항상 멀티파트 |
| 양수 | 기준보다 1바이트 작으면 단일 파트, 같거나 크면 멀티파트 |

## 검증 및 완료 기준

- 일반 번역 파일은 en 14,817개, ko_KR 14,825개 고유 키다. 양방향 키 차이와 중복 선언, 보간 인수 집합을 검사한다. 제품명과 기술 약어는 별도 판정한다.
- 정적 후보 192건은 공통 키 부재 47건, 영어 키 부재 8건, 문구 4건, 한국어 직접 표기 133건이다. 각 ID에 사용처·노출 조건·판정(실제 노출, 의도된 예외, 대체 처리, 미사용)·조치 근거를 남긴다. U 항목과 겹치면 연결하고 중복 합산하지 않는다.
- ConfigurationLocale.spec.js에서 현재 원문, 이전 원문, 미등록 원문, 필드 독립성, 신규 설정의 두 필드를 검증한다. 언어 변경 직후와 경로 이동 후 제목, 할당량 유무에 따른 버킷 표시도 검사한다.
- UI와 변경된 서버 모듈을 빌드한 뒤 Mold에서 한국어 → 영어 → 한국어 순으로 확인한다. V01~V89의 목록과 관련 상세·양식·오류 분기를 비교하고 미확인 조건은 기록한다. S3 양식은 저장하지 않는다.
- 글로벌 및 범위별 설정 상세와 그룹·하위 그룹을 확인한다. listConfigurations의 전체 페이지에서 name, displaytext, description만 비교한다. listConfigurationGroups도 대조한다. 기존 1,188개는 이슈 작성 시점의 수치이므로 재검증 시 실제 개수와 배포 버전, 미해결 예외를 기록한다. 설정값은 수집하거나 변경하지 않는다.
