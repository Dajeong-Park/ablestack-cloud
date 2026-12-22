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

## 정적 후보 판정

이슈의 S 번호로 추적한다. 조건부 노출은 화면 구성 또는 예외 처리 코드에서 확인한 사용처를 뜻한다. 정적 직접 참조가 없는 키는 동적 생성 가능성이 있어 삭제하지 않았다. 정적 분석 결과와 실제 브라우저 확인 결과는 구분한다.

| ID | 대표 소스 또는 직접 표기 | 적용 키 | 판정 및 조치 |
|---|---|---|---|
| S001 | views/infra/WallThresholdEditor.vue | `error.percent.outside.full` | 조건부 노출. 한영 키 등록 |
| S002 | views/infra/WallThresholdEditor.vue | `error.percent.range` | 조건부 노출. 한영 키 등록 |
| S003 | views/infra/IntegrityVerificationTab.vue | `label.action.delete.integrity.verification.results` | 조건부 노출. 한영 키 등록 |
| S004 | views/network/Ipv6FirewallRulesTab.vue | `label.action.delete.ip.v6.firewall` | 조건부 노출. 한영 키 등록 |
| S005 | components/view/ListView.vue | `label.action.disable.gpu.device` | 조건부 노출. 한영 키 등록 |
| S006 | components/view/ListView.vue | `label.action.enable.gpu.device` | 조건부 노출. 한영 키 등록 |
| S007 | views/infra/ListHostDevicesTab.vue | `label.allocate` | 조건부 노출. 한영 키 등록 |
| S008 | views/AutogenView.vue, views/event/EventDownload.vue | `label.annotation.admins.only` | 조건부 노출. 한영 키 등록 |
| S009 | views/AutogenView.vue, views/event/EventDownload.vue | `label.annotation.entity` | 조건부 노출. 한영 키 등록 |
| S010 | views/AutogenView.vue, views/event/EventDownload.vue | `label.annotation.entity.type` | 조건부 노출. 한영 키 등록 |
| S011 | views/compute/FtctlShapePlanDialog.vue | `label.computeoffering` | 조건부 노출. 한영 키 등록 |
| S012 | views/storage/SharedFSDeletion.vue | `label.delete.protection` | 조건부 노출. 한영 키 등록 |
| S013 | components/view/ListView.vue | `label.disable.gpu.device` | 조건부 노출. 한영 키 등록 |
| S014 | components/view/ListView.vue | `label.enable.gpu.device` | 조건부 노출. 한영 키 등록 |
| S015 | views/infra/PodUpdate.vue | `label.gateway.description` | 조건부 노출. 한영 키 등록 |
| S016 | views/infra/PodUpdate.vue | `label.netmask.description` | 조건부 노출. 한영 키 등록 |
| S017 | views/storage/HostLunDevicesTransfer.vue | `label.no.vm.assigned` | 조건부 노출. 한영 키 등록 |
| S018 | views/infra/AddPrimaryStorage.vue | `label.primera.password` | 조건부 노출. 한영 키 등록 |
| S019 | views/network/tungsten/FirewallRuleTab.vue | `label.remove.firewall.rule` | 조건부 노출. 한영 키 등록 |
| S020 | views/network/tungsten/FirewallTagTab.vue | `label.remove.tag` | 조건부 노출. 한영 키 등록 |
| S021 | views/tools/ImportVmTasks.vue | `label.source.host` | 조건부 노출. 한영 키 등록 |
| S022 | views/infra/ListHostDevicesTab.vue | `label.text` | 조건부 노출. 한영 키 등록 |
| S023 | views/infra/WallThresholdEditor.vue | `label.threshold.range` | 대체 문구 있음. 범위 레이블 등록 |
| S024 | views/network/tungsten/FirewallTagTab.vue | `message.adding.tag` | 조건부 노출. 한영 키 등록 |
| S025 | views/infra/ListHostDevicesTab.vue | `message.delete.device.allocation1` | 조건부 노출. 한영 키 등록 |
| S026 | views/compute/FtctlRestoreVolume.vue, views/compute/FtctlShapePlanDialog.vue 등 | `message.error` | 조건부 노출. 한영 키 등록 |
| S027 | views/infra/ListHostDevicesTab.vue | `message.error.create.vhba` | 조건부 노출. 한영 키 등록 |
| S028 | views/infra/ListHostDevicesTab.vue | `message.error.delete.vhba` | 조건부 노출. 한영 키 등록 |
| S029 | views/infra/ListHostDevicesTab.vue | `message.error.fetch.vhba.devices` | 조건부 노출. 한영 키 등록 |
| S030 | views/compute/backup/CreateBackupSchedule.vue | `message.error.fetch.vms` | 조건부 노출. 한영 키 등록 |
| S031 | views/infra/ListHostDevicesTab.vue, views/storage/HostLunDevicesTransfer.vue 등 | `message.error.invalid.resource` | 조건부 노출. 한영 키 등록 |
| S032 | views/offering/CloneComputeOffering.vue, views/offering/AddComputeOffering.vue | `message.error.number.minimum.one` | 조건부 노출. 한영 키 등록 |
| S033 | views/infra/ListHostDevicesTab.vue | `message.error.prepare.vhba.info` | 조건부 노출. 한영 키 등록 |
| S034 | views/storage/HostDevicesTransfer.vue | `message.error.select.vm` | 조건부 노출. 한영 키 등록 |
| S035 | views/storage/HostHbaDevicesTransfer.vue | `message.failed.to.allocate.hba.device` | 조건부 노출. 한영 키 등록 |
| S036 | views/storage/HostVhbaDevicesTransfer.vue | `message.failed.to.allocate.vhba.device` | 조건부 노출. 한영 키 등록 |
| S037 | views/infra/network/IpRangesTabGuest.vue | `message.ip.v6.prefix.deleted` | 조건부 노출. 한영 키 등록 |
| S038 | utils/templateTypePolicy.js, views/image/TemplateZoneOperations.vue 등 | `message.no.access` | 조건부 노출. 한영 키 등록 |
| S039 | views/infra/zone/ZoneWizardPhysicalNetworkSetupStep.vue | `message.no.support.tungsten.fabric` | 조건부 노출. 한영 키 등록 |
| S040 | views/storage/HostScsiDevicesTransfer.vue, views/storage/HostLunDevicesTransfer.vue 등 | `message.please.select.vm` | 조건부 노출. 한영 키 등록 |
| S041 | views/infra/ListHostDevicesTab.vue | `message.required.hba.device` | 조건부 노출. 한영 키 등록 |
| S042 | views/infra/ListHostDevicesTab.vue | `message.required.vhba.name` | 조건부 노출. 한영 키 등록 |
| S043 | views/infra/WallAlertSolutionTab.vue | `message.solution.empty` | 조건부 노출. 한영 키 등록 |
| S044 | views/network/tungsten/FirewallRuleTab.vue | `message.success.add.firewallrule` | 조건부 노출. 한영 키 등록 |
| S045 | views/infra/ListHostDevicesTab.vue | `message.vhba.name.length` | 조건부 노출. 한영 키 등록 |
| S046 | views/storage/HostVhbaDevicesTransfer.vue | `message.vm.must.be.running.for.device.allocation` | 조건부 노출. 한영 키 등록 |
| S047 | views/storage/HostHbaDevicesTransfer.vue, views/storage/HostVhbaDevicesTransfer.vue 등 | `message.warning` | 조건부 노출. 한영 키 등록 |
| S048 | 정적 호출 없음 | `label.quota.credits` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S049 | 정적 호출 없음 | `label.quota.statement.balance` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S050 | 정적 호출 없음 | `label.quota.statement.quota` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S051 | 정적 호출 없음 | `label.quota.usage` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S052 | 정적 호출 없음 | `label.vmscheduleactions` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S053 | 정적 호출 없음 | `message.error.fixed.offering.kvm` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S054 | 정적 호출 없음 | `message.error.remove.vm.schedule` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S055 | 정적 호출 없음 | `message.success.config.vm.schedule` | 정적 직접 참조 없음. 동적 호출에 대비해 언어 키 일치 |
| S056 | 정적 호출 없음 | `message.migrate.volume` | 보간 인수 복원. 직접 참조 없음 |
| S057 | views/infra/zone/ZoneWizardCoreZoneTypeStep.vue | `message.desc.basic.zone` | 기본 Zone의 3계층 설명 수정 |
| S058 | components/offering/ComputeOfferingForm.vue, views/compute/EditVM.vue 등 | `label.instance.lease.placeholder` | 양수 조건 명시 |
| S059 | views/storage/CreateSharedFS.vue, views/storage/SharedFSTab.vue | `label.smb.admin.permission` | SMB 권한과 도메인 역할 분리 |
| S060 | components/dr/DrCheckpointManager.vue · 미정리 자원 | `label.dr.cleanup.unresolved.resources` | 직접 표기 교체 |
| S061 | components/dr/DrCheckpointManager.vue · 미정리 자원 | `label.dr.cleanup.unresolved.resources` | 직접 표기 교체 |
| S062 | components/dr/DrCheckpointManager.vue · 최근 보존 개수 | `label.dr.cleanup.recent.checkpoints.to.keep` | 직접 표기 교체 |
| S063 | components/dr/DrCheckpointManager.vue · 보존 기간(일) | `label.dr.cleanup.retention.period.days` | 직접 표기 교체 |
| S064 | components/dr/DrCheckpointManager.vue · 체크포인트 목록 | `label.dr.cleanup.checkpoint.list` | 직접 표기 교체 |
| S065 | components/dr/DrCheckpointManager.vue · 활성·정리 중 | `label.dr.cleanup.active.or.being.cleaned.up` | 직접 표기 교체 |
| S066 | components/dr/DrCheckpointManager.vue · 정리 후보 | `label.dr.cleanup.cleanup.candidates` | 직접 표기 교체 |
| S067 | components/dr/DrCheckpointManager.vue · 정리 완료 | `label.dr.cleanup.cleaned.up` | 직접 표기 교체 |
| S068 | components/dr/DrCheckpointManager.vue · 미리보기 | `label.dr.cleanup.preview` | 직접 표기 교체 |
| S069 | components/dr/DrCheckpointManager.vue · 선택한 세트 정리 | `label.dr.cleanup.clean.up.selected.sets` | 직접 표기 교체 |
| S070 | components/dr/DrCheckpointManager.vue · 자동 정리 | `label.dr.cleanup.automatic.cleanup` | 직접 표기 교체 |
| S071 | components/dr/DrCheckpointManager.vue · 실행 간격(분) | `label.dr.cleanup.run.interval.minutes` | 직접 표기 교체 |
| S072 | components/dr/DrCheckpointManager.vue · 실행 간격(분) | `label.dr.cleanup.run.interval.minutes` | 직접 표기 교체 |
| S073 | components/dr/DrCheckpointManager.vue · 회당 최대 정리 개수 | `label.dr.cleanup.maximum.sets.per.run` | 직접 표기 교체 |
| S074 | components/dr/DrCheckpointManager.vue · 회당 최대 정리 개수 | `label.dr.cleanup.maximum.sets.per.run` | 직접 표기 교체 |
| S075 | components/dr/DrCheckpointManager.vue · 정책 저장 | `label.dr.cleanup.save.policy` | 직접 표기 교체 |
| S076 | components/dr/DrCheckpointManager.vue · 권장 예산 적용 | `label.dr.cleanup.apply.recommended.budget` | 직접 표기 교체 |
| S077 | components/dr/DrCheckpointManager.vue · 보존 수량 출처 | `label.dr.cleanup.retention.count.source` | 직접 표기 교체 |
| S078 | components/dr/DrCheckpointManager.vue · 정리 후보 추정 | `label.dr.cleanup.estimated.cleanup.candidates` | 직접 표기 교체 |
| S079 | components/dr/DrCheckpointManager.vue · 정리 중 / 정리 완료 | `label.dr.cleanup.in.progress.cleaned.up` | 직접 표기 교체 |
| S080 | components/dr/DrCheckpointManager.vue · 가장 오래된 후보 | `label.dr.cleanup.oldest.candidate` | 직접 표기 교체 |
| S081 | components/dr/DrCheckpointManager.vue · 파일시스템 가용 / 전체 | `label.dr.cleanup.available.total.filesystem.space` | 직접 표기 교체 |
| S082 | components/dr/DrCheckpointManager.vue · 매니페스트 확인 필요 | `label.dr.cleanup.manifests.requiring.review` | 직접 표기 교체 |
| S083 | components/dr/DrCheckpointManager.vue · 구형 RBD 세트 소유권 확인 필 | `label.dr.cleanup.legacy.rbd.sets.requiring.ownership` | 직접 표기 교체 |
| S084 | components/dr/DrCheckpointManager.vue · 마지막 자동 정리 | `label.dr.cleanup.last.automatic.cleanup` | 직접 표기 교체 |
| S085 | components/dr/DrCheckpointManager.vue · 대기 또는 재시도 사유 | `label.dr.cleanup.reason.for.waiting.or.retrying` | 직접 표기 교체 |
| S086 | components/dr/DrCheckpointManager.vue · 최근 정리 실패 | `label.dr.cleanup.most.recent.cleanup.failure` | 직접 표기 교체 |
| S087 | components/dr/DrCheckpointManager.vue · 다음 재시도 | `label.dr.cleanup.next.retry` | 직접 표기 교체 |
| S088 | components/dr/DrCheckpointManager.vue · 실행 결과 | `label.dr.cleanup.result` | 직접 표기 교체 |
| S089 | components/dr/DrCheckpointManager.vue · 보존 사유 | `label.dr.cleanup.retention.reason` | 직접 표기 교체 |
| S090 | components/dr/DrCheckpointManager.vue · 저장 위치 확인 필요 | `label.dr.cleanup.check.storage.location` | 직접 표기 교체 |
| S091 | components/dr/DrCheckpointManager.vue · 상세 및 재정리 | `label.dr.cleanup.details.and.retry` | 직접 표기 교체 |
| S092 | components/dr/DrCheckpointManager.vue · 할당량은 공유 블록을 포함할 수  | `label.dr.cleanup.allocated.space.may.include.shared` | 직접 표기 교체 |
| S093 | components/dr/DrCheckpointManager.vue · 등록 해제 자원 상세 | `label.dr.cleanup.resources.from.unregistered.plans` | 직접 표기 교체 |
| S094 | components/dr/DrCheckpointManager.vue · 마지막 확인 | `label.dr.cleanup.last.checked` | 직접 표기 교체 |
| S095 | components/dr/DrCheckpointManager.vue · 원격 원본 작업자 | `label.dr.cleanup.remote.source.worker` | 직접 표기 교체 |
| S096 | components/dr/DrCheckpointManager.vue · 저장소 측 작업자 | `label.dr.cleanup.storage.worker` | 직접 표기 교체 |
| S097 | components/dr/DrCheckpointManager.vue · 저장된 작업자 정보 없음 | `label.dr.cleanup.no.saved.worker.details` | 직접 표기 교체 |
| S098 | components/dr/DrCheckpointManager.vue · 수동 처리 기록 | `label.dr.cleanup.record.manual.action` | 직접 표기 교체 |
| S099 | components/dr/DrCheckpointManager.vue · 원격 상태 다시 조회 | `label.dr.cleanup.refresh.remote.status` | 직접 표기 교체 |
| S100 | components/dr/DrCheckpointManager.vue · 수동 처리 기록 | `label.dr.cleanup.record.manual.action` | 직접 표기 교체 |
| S101 | components/dr/DrCheckpointManager.vue · 등록 해제된 계획의 복제 작업자와 | `label.dr.cleanup.stop.replication.workers.and.exports` | 직접 표기 교체 |
| S102 | components/dr/DrCheckpointManager.vue · 운영자 처리 사유를 남긴 뒤 원격 | `label.dr.cleanup.record.the.reason.for.manual` | 직접 표기 교체 |
| S103 | components/dr/DrCheckpointManager.vue · 처리 사유 | `label.dr.cleanup.reason.for.intervention` | 직접 표기 교체 |
| S104 | components/dr/DrCheckpointManager.vue · 선택한 체크포인트 세트 정리 | `label.dr.cleanup.clean.up.selected.checkpoint.sets` | 직접 표기 교체 |
| S105 | components/dr/DrCheckpointManager.vue · 정리 사유 | `label.dr.cleanup.reason.for.cleanup` | 직접 표기 교체 |
| S106 | components/dr/DrCheckpointManager.vue · 선택한 복구 지점을 더 이상 사용 | `label.dr.cleanup.i.have.confirmed.that.the` | 직접 표기 교체 |
| S107 | components/dr/DrCheckpointManager.vue · 체크포인트 | `label.dr.cleanup.checkpoint` | 직접 표기 교체 |
| S108 | components/dr/DrCheckpointManager.vue · 상태 | `label.dr.cleanup.state` | 직접 표기 교체 |
| S109 | components/dr/DrCheckpointManager.vue · 보존 사유 | `label.dr.cleanup.retention.reason` | 직접 표기 교체 |
| S110 | components/dr/DrCheckpointManager.vue · 체크포인트 | `label.dr.cleanup.checkpoint` | 직접 표기 교체 |
| S111 | components/dr/DrCheckpointManager.vue · 상태 | `label.dr.cleanup.state` | 직접 표기 교체 |
| S112 | components/dr/DrCheckpointManager.vue · 논리 / 할당 용량 | `label.dr.cleanup.logical.allocated.size` | 직접 표기 교체 |
| S113 | components/dr/DrCheckpointManager.vue · 보존 사유 | `label.dr.cleanup.retention.reason` | 직접 표기 교체 |
| S114 | components/dr/DrCheckpointManager.vue · 소유 자원 | `label.dr.cleanup.owned.resources` | 직접 표기 교체 |
| S115 | components/dr/DrCheckpointManager.vue · 계획 이름 | `label.dr.cleanup.plan.name` | 직접 표기 교체 |
| S116 | components/dr/DrCheckpointManager.vue · 계획 UUID | `label.dr.cleanup.plan.uuid` | 직접 표기 교체 |
| S117 | components/dr/DrCheckpointManager.vue · 정리 상태 | `label.dr.cleanup.cleanup.state` | 직접 표기 교체 |
| S118 | components/dr/DrCheckpointManager.vue · 보존 자원 위치 | `label.dr.cleanup.retained.resource.location` | 직접 표기 교체 |
| S119 | components/dr/DrCheckpointManager.vue · 작업 | `label.dr.cleanup.actions` | 직접 표기 교체 |
| S120 | components/header/AutoAlertBanner.vue · 내용이 없습니다. | `label.alert.no.content.available` | 직접 표기 교체 |
| S121 | components/storage/AdDomainProgressPanel.vue · 서비스 이름 적용 | `label.smb.names.apply.service.names` | 직접 표기 교체 |
| S122 | components/storage/AdDomainProgressPanel.vue · 성공한 가입과 SMB 서비스는 유 | `label.smb.names.the.domain.join.and.smb` | 직접 표기 교체 |
| S123 | components/storage/AdDomainProgressPanel.vue · 이름 작업 보기 | `label.smb.names.view.name.operation` | 직접 표기 교체 |
| S124 | components/storage/StorageSmbServiceNamesTab.vue · 서비스 이름 추가 | `label.smb.names.add.service.name` | 직접 표기 교체 |
| S125 | components/storage/StorageSmbServiceNamesTab.vue · 기본 이름 등록 | `label.smb.names.register.primary.name` | 직접 표기 교체 |
| S126 | components/storage/StorageSmbServiceNamesTab.vue · 이름 작업은 SMB 공유·접근 권 | `label.smb.names.name.operations.do.not.change` | 직접 표기 교체 |
| S127 | components/storage/StorageSmbServiceNamesTab.vue · 런타임 보기 | `label.smb.names.view.runtime` | 직접 표기 교체 |
| S128 | components/storage/StorageSmbServiceNamesTab.vue · AD 도메인 | `label.smb.names.ad.domain` | 직접 표기 교체 |
| S129 | components/storage/StorageSmbServiceNamesTab.vue · 기본 FQDN | `label.smb.names.primary.fqdn` | 직접 표기 교체 |
| S130 | components/storage/StorageSmbServiceNamesTab.vue · 컴퓨터 계정 | `label.smb.names.computer.account` | 직접 표기 교체 |
| S131 | components/storage/StorageSmbServiceNamesTab.vue · 이름 관측 | `label.smb.names.name.status` | 직접 표기 교체 |
| S132 | components/storage/StorageSmbServiceNamesTab.vue · 기본 | `label.smb.names.default` | 직접 표기 교체 |
| S133 | components/storage/StorageSmbServiceNamesTab.vue · 서비스 이름 | `label.smb.names.service.name` | 직접 표기 교체 |
| S134 | components/storage/StorageSmbServiceNamesTab.vue · 엔드포인트 | `label.smb.names.endpoint` | 직접 표기 교체 |
| S135 | components/storage/StorageSmbServiceNamesTab.vue · AD 컴퓨터 GUID | `label.smb.names.ad.computer.guid` | 직접 표기 교체 |
| S136 | components/storage/StorageSmbServiceNamesTab.vue · DNS 객체 GUID | `label.smb.names.dns.object.guid` | 직접 표기 교체 |
| S137 | components/storage/StorageSmbServiceNamesTab.vue · DNS / SPN 소유권 | `label.smb.names.dns.spn.ownership` | 직접 표기 교체 |
| S138 | components/storage/StorageSmbServiceNamesTab.vue · 이름 유형 | `label.smb.names.name.type` | 직접 표기 교체 |
| S139 | components/storage/StorageSmbServiceNamesTab.vue · SMB 엔드포인트 | `label.smb.names.smb.endpoint` | 직접 표기 교체 |
| S140 | components/storage/StorageSmbServiceNamesTab.vue · 주 IP · 기본 리스너 | `label.smb.names.primary.ip.and.default.listener` | 직접 표기 교체 |
| S141 | components/storage/StorageSmbServiceNamesTab.vue · 이름 정리는 이미 발급된 Kerb | `label.smb.names.cleaning.up.names.does.not` | 직접 표기 교체 |
| S142 | components/storage/StorageSmbServiceNamesTab.vue · 일회성 AD 사용자 | `label.smb.names.ad.username.for.this.operation` | 직접 표기 교체 |
| S143 | components/storage/StorageSmbServiceNamesTab.vue · 일회성 AD 암호 | `label.smb.names.ad.password.for.this.operation` | 직접 표기 교체 |
| S144 | components/storage/StorageSmbServiceNamesTab.vue · 등록·정리 권한이 위임된 계정을  | `label.smb.names.use.an.account.with.delegated` | 직접 표기 교체 |
| S145 | components/storage/StorageSmbServiceNamesTab.vue · 대상 FQDN | `label.smb.names.target.fqdn` | 직접 표기 교체 |
| S146 | components/storage/StorageSmbServiceNamesTab.vue · 검증된 SMB 엔드포인트 | `label.smb.names.verified.smb.endpoint` | 직접 표기 교체 |
| S147 | components/storage/StorageSmbServiceNamesTab.vue · DNS A 처리 | `label.smb.names.dns.a.record.handling` | 직접 표기 교체 |
| S148 | components/storage/StorageSmbServiceNamesTab.vue · CIFS SPN 처리 | `label.smb.names.cifs.spn.handling` | 직접 표기 교체 |
| S149 | components/storage/StorageSmbServiceNamesTab.vue · 공유·ACL·DATA 보존 · 서 | `label.smb.names.shares.acls.and.data.are` | 직접 표기 교체 |
| S150 | components/storage/StorageSmbServiceNamesTab.vue · 적용 영향 | `label.smb.names.impact` | 직접 표기 교체 |
| S151 | components/storage/StorageSmbServiceNamesTab.vue · 사전 점검 | `label.smb.names.preflight.check` | 직접 표기 교체 |
| S152 | components/storage/StorageSmbServiceNamesTab.vue · DNS / SPN 소유권 | `label.smb.names.dns.spn.ownership` | 직접 표기 교체 |
| S153 | components/storage/StorageSmbServiceNamesTab.vue · SMB 엔드포인트 | `label.smb.names.smb.endpoint` | 직접 표기 교체 |
| S154 | components/storage/StorageSmbServiceNamesTab.vue · 관측 | `label.smb.names.observation` | 직접 표기 교체 |
| S155 | components/storage/StorageSmbServiceNamesTab.vue · 서비스 이름 | `label.smb.names.service.name` | 직접 표기 교체 |
| S156 | components/view/InfoCard.vue · 사용량 | `label.bucket.usage` | U14와 중복. 버킷 사용량 키 적용 |
| S157 | views/infra/ListHostDevicesTab.vue · 할당 해제할 VM 선택 | `label.host.device.select.the.instance.to.release` | 직접 표기 교체 |
| S158 | views/storage/SharedFSTab.vue · 가입 후 등록할 서비스 별칭 (선 | `label.smb.names.service.aliases.to.register.after` | 직접 표기 교체 |
| S159 | views/storage/SharedFSTab.vue · 가입·SMB 적용 후 별칭을 순차 | `label.smb.names.aliases.are.checked.and.registered` | 직접 표기 교체 |
| S160 | views/storage/StorageServiceRuntimeUpgrade.vue · 이전 런타임 복구 | `label.storage.runtime.restore.previous.runtime` | 직접 표기 교체 |
| S161 | views/storage/StorageServiceRuntimeUpgrade.vue · OS·커널·공용 라이브러리와 DA | `label.storage.runtime.the.os.kernel.shared.libraries` | 직접 표기 교체 |
| S162 | views/storage/StorageServiceRuntimeUpgrade.vue · 업그레이드 준비에서 승인된 서명  | `label.storage.runtime.register.the.approved.signed.bundle` | 직접 표기 교체 |
| S163 | views/storage/StorageServiceRuntimeUpgrade.vue · 현재 상태를 조회한 뒤 같은 작업 | `label.storage.runtime.check.the.current.status.before` | 직접 표기 교체 |
| S164 | views/storage/StorageServiceRuntimeUpgrade.vue · 템플릿 | `label.storage.runtime.template` | 직접 표기 교체 |
| S165 | views/storage/StorageServiceRuntimeUpgrade.vue · 현재 런타임 | `label.storage.runtime.current.runtime` | 직접 표기 교체 |
| S166 | views/storage/StorageServiceRuntimeUpgrade.vue · 이전 런타임 | `label.storage.runtime.previous.runtime` | 직접 표기 교체 |
| S167 | views/storage/StorageServiceRuntimeUpgrade.vue · 지원 상태 | `label.storage.runtime.support.status` | 직접 표기 교체 |
| S168 | views/storage/StorageServiceRuntimeUpgrade.vue · 실행 파일 검증 | `label.storage.runtime.executable.verification` | 직접 표기 교체 |
| S169 | views/storage/StorageServiceRuntimeUpgrade.vue · ABI / 설정 스키마 | `label.storage.runtime.abi.configuration.schema` | 직접 표기 교체 |
| S170 | views/storage/StorageServiceRuntimeUpgrade.vue · 상세 | `label.storage.runtime.details` | 직접 표기 교체 |
| S171 | views/storage/StorageServiceRuntimeUpgrade.vue · Storage Service 런타 | `label.storage.runtime.storage.service.runtime.upgrade` | 직접 표기 교체 |
| S172 | views/storage/StorageServiceRuntimeUpgrade.vue · 현재 버전 | `label.storage.runtime.current.version` | 직접 표기 교체 |
| S173 | views/storage/StorageServiceRuntimeUpgrade.vue · 대상 버전 | `label.storage.runtime.target.version` | 직접 표기 교체 |
| S174 | views/storage/StorageServiceRuntimeUpgrade.vue · 서비스 영향 | `label.storage.runtime.service.impact` | 직접 표기 교체 |
| S175 | views/storage/StorageServiceRuntimeUpgrade.vue · 서명키 ID | `label.storage.runtime.signing.key.id` | 직접 표기 교체 |
| S176 | views/storage/StorageServiceRuntimeUpgrade.vue · 현재 버전과 검증 결과를 확인했으 | `label.storage.runtime.i.have.checked.the.version` | 직접 표기 교체 |
| S177 | views/storage/StorageServiceRuntimeUpgrade.vue · 취소 | `label.storage.runtime.cancel` | 직접 표기 교체 |
| S178 | views/storage/StorageServiceRuntimeUpgrade.vue · 적용 | `label.storage.runtime.apply` | 직접 표기 교체 |
| S179 | views/storage/StorageServiceRuntimeUpgrade.vue · 다운로드·검증 | `label.storage.runtime.download.and.verify` | 직접 표기 교체 |
| S180 | views/storage/StorageServiceRuntimeUpgrade.vue · 이전 런타임 복구 | `label.storage.runtime.restore.previous.runtime` | 직접 표기 교체 |
| S181 | views/storage/StorageServiceRuntimeUpgrade.vue · 현재 공유 설정과 DATA를 유지 | `label.storage.runtime.current.shares.and.data.are` | 직접 표기 교체 |
| S182 | views/storage/StorageServiceRuntimeUpgrade.vue · 취소 | `label.storage.runtime.cancel` | 직접 표기 교체 |
| S183 | views/storage/StorageServiceRuntimeUpgrade.vue · 복구 | `label.storage.runtime.restore` | 직접 표기 교체 |
| S184 | views/storage/StorageServiceRuntimeUpgrade.vue · 런타임 작업 상세 | `label.storage.runtime.runtime.operation.details` | 직접 표기 교체 |
| S185 | views/storage/StorageServiceRuntimeUpgrade.vue · 시작 시각 | `label.storage.runtime.start.time` | 직접 표기 교체 |
| S186 | views/storage/StorageServiceRuntimeUpgrade.vue · 대상 버전 | `label.storage.runtime.target.version` | 직접 표기 교체 |
| S187 | views/storage/StorageServiceRuntimeUpgrade.vue · 단계 | `label.storage.runtime.phase` | 직접 표기 교체 |
| S188 | views/storage/StorageServiceRuntimeUpgrade.vue · 상태 | `label.storage.runtime.state` | 직접 표기 교체 |
| S189 | views/storage/StorageServiceRuntimeUpgrade.vue · 작업 | `label.storage.runtime.actions` | 직접 표기 교체 |
| S190 | views/storage/StorageServiceRuntimeUpgrade.vue · 실제 SHA-256 | `label.storage.runtime.actual.sha.256` | 직접 표기 교체 |
| S191 | views/storage/StorageServiceRuntimeUpgrade.vue · 파일 | `label.storage.runtime.file` | 직접 표기 교체 |
| S192 | views/storage/StorageServiceRuntimeUpgrade.vue · Storage Service 런타 | `label.storage.runtime.storage.service.runtime` | 직접 표기 교체 |
