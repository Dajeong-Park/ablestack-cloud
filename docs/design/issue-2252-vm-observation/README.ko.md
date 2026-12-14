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

# Mold 가상머신 관측 및 사용자 조치 설계안

[Epic #2252](https://github.com/ablecloud-team/ablestack-cloud/issues/2252) · KVM 사용자 가상머신 · [기존 UI 준수 및 필수 검증표](ui-verification.ko.md)

**결정안**　hangctl은 호스트에서 관측만 수행합니다. Mold는 기존 가상머신 상세에서 사용자가 판단할 근거를 제공하고, 권한이 있는 사용자가 기존 전원 메뉴에서 명시적으로 실행한 요청만 처리합니다. 경고가 오래 지속되거나 담당자가 응답하지 않아도 이번 연동이 전원 명령을 보내지 않습니다.

[시험 클러스터 적용 및 검증 결과](validation.ko.md) · [화면 실측값](ui-measurements.ko.md)

## 구현 순서

| 우선순위 | 작업 | 선행 이슈 |
| --- | --- | --- |
| P0-1 | [#2253 hangctl 관측 전용 경계와 JSONL 표본 계약 확정](https://github.com/ablecloud-team/ablestack-cloud/issues/2253) | 독립 착수 |
| P0-2 | [#2254 KVM Agent의 읽기 전용 관측 수집과 호스트 단위 배치 전달](https://github.com/ablecloud-team/ablestack-cloud/issues/2254) | #2253 |
| P0-3 | [#2255 관리 서버의 최신 관측 저장과 다중 서버 재전송 정합성](https://github.com/ablecloud-team/ablestack-cloud/issues/2255) | #2254 |
| P0-4 | [#2256 기존 Mold UI 기준 화면과 라이트·다크 검증 규격 확정](https://github.com/ablecloud-team/ablestack-cloud/issues/2256) | 독립 착수 |
| P1-1 | [#2257 기존 가상머신 조회 API의 관측 요약과 계정별 접근 제어](https://github.com/ablecloud-team/ablestack-cloud/issues/2257) | #2255 |
| P1-2 | [#2258 VM 이상·수집 단절·정상화의 기존 Mold 이벤트 기록과 중복 방지](https://github.com/ablecloud-team/ablestack-cloud/issues/2258) | #2255 |
| P1-3 | [#2259 가상머신 목록의 관측 상태 열과 기존 전원 상태 분리](https://github.com/ablecloud-team/ablestack-cloud/issues/2259) | #2256, #2257 |
| P1-4 | [#2260 가상머신 상세 상단 관측 요약과 판정 근거 펼침 영역](https://github.com/ablecloud-team/ablestack-cloud/issues/2260) | #2256, #2257 |
| P2-1 | [#2261 Kubernetes 워커의 Node Lease와 게스트·I/O 관측 근거 표시](https://github.com/ablecloud-team/ablestack-cloud/issues/2261) | #2257, #2260 |
| P2-2 | [#2262 이벤트·메트릭·Wall·코멘트로 이어지는 확인 및 인계 흐름](https://github.com/ablecloud-team/ablestack-cloud/issues/2262) | #2258, #2260 |
| P2-3 | [#2263 기존 전원 작업 확인 창의 영향 안내와 권한·중복 요청 보호](https://github.com/ablecloud-team/ablestack-cloud/issues/2263) | #2259, #2260, #2258 |
| P3-1 | [#2264 UI 필수 승인 시험 · 양쪽 테마 가독성·반응형 배치·권한별 회귀](https://github.com/ablecloud-team/ablestack-cloud/issues/2264) | #2256, #2259, #2260, #2261, #2262, #2263 |
| P3-2 | [#2265 격리 통합 시험과 관측 전용 단계별 적용·원복 검증](https://github.com/ablecloud-team/ablestack-cloud/issues/2265) | #2255, #2258, #2261, #2262, #2263, #2264 |

P0에서 관측 경계와 기준 화면을 정합니다. P1과 P2는 각 선행 작업이 끝난 순서대로 진행합니다. UI 검증은 화면별 구현 시점과 P3 통합 시점에 모두 필요합니다. P3 검증이 완료되지 않으면 운영 적용을 확대하지 않습니다. 이 설계 문서는 구현과 승인 결과를 대신하지 않습니다.

## 1. 사용자가 확인하고 결정하는 흐름

1. **가상머신 목록에서 대상을 찾습니다.** 기존 전원 상태 옆에 ‘관측’ 열을 선택적으로 표시합니다. 예를 들어 같은 행에 `Running`과 ‘QMP 응답 지연 · 활동 확인’이 함께 보입니다. 이상이 발생하면 해당 VM과 연결된 기존 이벤트 목록·사이드바에서도 찾을 수 있습니다.
2. **가상머신 → 상세에서 근거를 봅니다.** 상단에 이상 유형, 최근 관측 시각과 경과 시간, 사용자에게 필요한 확인 사항을 표시합니다. ‘판정 근거’를 펼치면 QMP와 실행 정지 시간, 발신·디스크·게스트·공유 경로의 근거를 보여 줍니다. 마지막으로 확인된 정상 시각과 자료가 끊긴 시각을 구분합니다.
3. **기존 화면에서 교차 확인합니다.** ‘메트릭’에서 CPU·디스크·네트워크 추이를 확인하고, 사용 가능한 경우 ‘실시간 모니터링’으로 Wall을 엽니다. ‘이벤트’에서 같은 시각의 이주·백업·전원 작업을 대조합니다. 콘솔과 서비스 확인은 사용자가 직접 시작합니다. QGA에 의존하는 ‘프로세스’ 조회는 선택 사항입니다.
4. **사용자가 대응 방향을 정합니다.** 조치 없이 관찰을 계속하거나, 기존 ‘코멘트’에 사건 번호·영향·담당자·다음 확인 시각을 기록하거나, 운영 담당자에게 전달할 수 있습니다. 권한이 있으면 기존 ‘재시작’ 또는 ‘정지’ 메뉴로 이동해 별도로 확인합니다. ‘시작’은 기존 시작 가능 상태에서만 제공합니다.
5. **결과를 구분합니다.** 요청한 사람, 비동기 작업 결과, 현재 전원 상태, 새 게스트 응답, 업무 서비스의 실제 회복은 서로 다른 사실입니다. 사용자가 새 Pod 요청이나 서비스 응답을 직접 검증한 결과는 코멘트에 남깁니다. 관측 경고 해제와 서비스 복구 완료를 동일시하지 않습니다.

### 예시로 살펴보는 예시 워커 A

아래는 격리 시험에서 QMP 응답 지연을 주입한 결과를 활용한 표시 예시입니다.

> **예시 워커 A　Running　│　QMP 응답 지연 · VM 활동 확인**<br>
> QMP 무응답 130초　·　실행 정지 누적 0초　·　자동 조치 꺼짐<br>
> VM 발신이 증가했고 게스트가 응답했습니다. 14회 중 13회에서 Node Lease 갱신을 확인했습니다.<br>
> **먼저 확인할 항목**　서비스 응답, 메트릭 공백, 동시 작업 이력<br>
> **연결 화면**　메트릭　·　이벤트　·　코멘트　·　실시간 모니터링

## 2. 기존 Mold 기능을 활용하는 범위

| 구분 | 현재 제공하는 기능 | 제안하는 변경 |
| --- | --- | --- |
| 가상머신 목록 | `listVirtualMachines`, `listVirtualMachinesMetrics`, 전원 상태 및 선택 열 | 권한 범위에서 관측 요약을 일괄 병합합니다. `state`, HA, `hostcontrolstate` 값은 그대로 둡니다. |
| 가상머신 상세 | `InstanceTab.vue`의 상세 탭과 기존 상단 경고 영역 | 관측 요약 한 줄과 펼침형 ‘판정 근거’를 추가합니다. 정상 시에는 작은 요약만 노출합니다. |
| 상태 요약 제공 | Guest Network의 정기 수집·최신 상태 저장·목록 일괄 조회 방식 | 같은 수집 구조와 접근 검사 방식을 사용합니다. 관측 데이터는 게스트 네트워크 자료와 분리합니다. |
| 메트릭 / 실시간 모니터링 | `StatsTab`, `listVirtualMachinesUsageHistory`, VM UUID 기반 Wall 링크 | 기존 차트와 링크를 사용합니다. Wall이 끊겨도 Mold의 마지막 관측 시각과 이벤트가 남습니다. |
| 이벤트 | `listEvents`, VM별 이벤트, 전역 이벤트 목록·타임라인, 이벤트 사이드바 | 상태가 바뀔 때만 새 이벤트 유형을 기록합니다. 현행 검색·권한·보존 기준을 따릅니다. |
| 코멘트 | `listAnnotations`, `addAnnotation`, 관리자 전용 공개 범위 | 사건 식별자를 복사할 수 있게 합니다. 코멘트는 확인·인계 기록이며 다른 조치를 승인하지 않습니다. |
| 수동 작업 | 콘솔, 재시작, 정지, 시작, 기존 확인 창·비동기 작업 이력 | 관측 요약과 주의 문구를 확인 창에 표시합니다. 자동 선택, 자동 재시도, 새 권한 부여는 없습니다. |

기본안에는 별도 장애 포털, 새 전원 API, 별도 알림 서버, 별도 티켓 상태 관리가 없습니다. 기존 이벤트 사이드바는 최근 항목을 제공하므로 지속 장애는 VM 상세의 현재 상태에서도 계속 보여 줍니다. 관리자용 `listAlerts` 및 Wall 규칙 배너는 별도 경로입니다. VM 이벤트만 만들면 Wall 경보·메일·문자가 자동 발송된다고 가정하지 않습니다.

### UI 공통 원칙

현행 Mold 가상머신 화면을 디자인 기준으로 삼습니다. 테마 토큰과 공통 표·탭·경고·모달 구성요소를 그대로 사용합니다. 사용자별 작업 권한과 목록의 고정 헤더·하단, 상세 스크롤 구조를 유지합니다. 라이트·다크의 텍스트와 상태 표시 대비, 작은 화면의 버튼 배치, 테마 전환 중 문맥 유지를 [필수 검증표](ui-verification.ko.md)에 따라 입증합니다.

## 3. 사용자가 볼 상태와 판단 근거

전원 상태, 데이터 신선도, 관측 결과, 업무 서비스 확인 여부를 별도로 표현합니다. 색상과 함께 짧은 한글 문구를 사용합니다. 모든 시간은 원본을 보존한 뒤 사용자 시간대로 표시하고 경과 시간은 호스트의 단조 시계를 사용합니다.

| 화면 문구 | 판정 기준 | 사용자에게 보여 줄 다음 확인 항목 |
| --- | --- | --- |
| QMP 정상 | `HEALTHY` | QGA 미검사·미설치와 초기 표본 수집 중 여부를 별도로 표시합니다. 업무 서비스의 정상 여부는 별도입니다. |
| 응답 지연 · 활동 확인 | `QMP_DEGRADED` | 어떤 활동이 유지되는지 명시합니다. VM 발신과 QGA·Lease를 보고 서비스 및 제어 경로를 확인합니다. |
| 게스트 응답 확인 필요 | `GUEST_UNRESPONSIVE` | QMP 응답과 게스트 응답을 분리해 표시합니다. 콘솔, 워커 Ready, 서비스 접근성을 확인합니다. |
| 공유 경로 점검 필요 | `HOST_DEGRADED`, `STORAGE_DEGRADED`, `IO_STALLED` | 관리자는 동일 호스트·스토리지의 지연을 확인합니다. 일반 사용자에게는 다른 고객의 VM·호스트 정보를 숨깁니다. |
| 작업 보호 중 | `PROTECTED` 또는 확인된 작업·관리자 일시정지·잠금 | 작업 유형과 시작 시각을 가능한 범위에서 표시합니다. 작업 담당자 또는 작업 이력을 우선 확인합니다. |
| 판단 근거 부족 | `UNKNOWN`, 작업 조회 실패, 장치 교체, 지연 쓰기만 진행 | 확인할 수 없는 항목과 사유를 표시합니다. 새 관측이나 별도 콘솔·서비스 확인을 기다립니다. |
| 실행 정지 의심 | `SUSPECT` | 연속 표본, 정지 시간과 기준값, 보호 조건을 표시합니다. 확인 기준 전에는 정지 확정으로 표시하지 않습니다. |
| 실행 정지 감지 · 사용자 확인 필요 | `HANG_CONFIRMED` | 확인된 실행 정지 신호, VM 발신·디스크 진행, 공유 경로, 보호 여부를 표시합니다. 콘솔 및 업무 영향 확인 후 기존 작업 메뉴에서 판단합니다. |
| 관측 지연 / 수집 중단 | 최신 유효 표본 만료, Agent 연결 끊김, 수집 오류 | 마지막 관측과 수신 시각, 마지막 결과를 과거 정보로 표시합니다. 장애 자체와 관측 경로의 실패를 분리합니다. |
| 응답 재개 / 게스트 회복 확인 | 정상 표본 재수신 또는 검증된 `RECOVERED` | 어떤 신호가 언제 회복됐는지 표시합니다. 사용자 조치 후에는 Mold 작업과 새 세대 응답을 따로 확인합니다. |

**표시 우선순위**　미지원·미활성·정지된 VM은 각각 ‘관측 미지원’, ‘관측 꺼짐’, ‘관측 대상 아님’으로 표시합니다. 실행 세대가 바뀌었거나 자료가 만료되면 ‘새 관측 대기’ 또는 ‘관측 지연’을 우선합니다. 이전 경고는 마지막 상태로 남깁니다. 신선한 자료에서는 작업 보호와 공유 장애 사유를 먼저 보여 줍니다. 정상으로 돌아왔을 때만 이전 경고를 해제합니다.

### 판정 근거 펼침 영역

- **관측 시각**　마지막 완전한 판정, 현재 호스트 수신 시각, 시료 간격, 최근 정상 시각과 수집 누락 사유를 구분합니다.
- **제어 및 실행**　QMP 최근 응답 시간 또는 시간 초과, 연속 실패 횟수, QMP 무응답 경과, 실행 정지 누적, 판정 기준, 서로 다른 최종 확인 횟수를 표시합니다. QMP 시간 초과를 0ms로 표시하지 않습니다.
- **활동**　호스트 TAP 기준 VM 발신과 유입, 드롭, 디스크 읽기·쓰기 완료·대기, writeback 보조 신호와 vCPU 진행 여부를 같은 구간으로 묶습니다. 외부 유입이나 지연 쓰기만으로 게스트가 계속 실행 중이라고 표시하지 않습니다.
- **게스트 및 워커**　QGA 응답, 미검사, 미설치, 권한 부족, 시간 초과를 구분합니다. 바인딩이 검증된 워커에서만 Node Lease 갱신·자료 신선도·Ready를 표시합니다. API 불통과 Lease 중단을 구분합니다. 일반 VM은 ‘해당 없음’입니다.
- **보호 및 운영자 진단**　이주·백업·FT·관리자 일시정지와 공통 장애를 표시합니다. 관리자에게만 커널 대기·컴팩션·THP·PSI의 정제된 요약을 제공합니다. PSI 미지원은 ‘수집 불가’입니다. `khugepaged` D 상태가 발견돼도 원인 확정으로 표시하지 않습니다.

## 4. 수집과 전달 설계

```text
호스트 hangctl 정기 관측
  └─ JSONL v2 사건 및 표본
       └─ Mold Agent의 읽기 전용 로컬 요약
            └─ 기존 AgentManager 통신을 통한 호스트별 일괄 조회
                 ├─ VM별 최신 요약 한 건 → 기존 VM 목록·상세
                 └─ 상태 전이 → 기존 VM 이벤트·사이드바

사용자 → 현행 권한·확인 창 → Mold 전원 API → 비동기 작업 및 감사 이벤트
```

### 4.1 호스트와 hangctl

- 운영 프로필은 `HANGCTL_AUTO_RECOVERY_ENABLED=0`을 유지합니다. VM별 정책은 `observe`입니다. 이 연동에서 호스트 조치도 위임하지 않으므로 별도 libvirtd 자동 재시작 옵션도 비활성 상태를 확인합니다. 기존 Mold HA·FT·예약 작업은 독립 정책이므로 변경하지 않습니다.
- 화면에서 ‘관측 전용’은 실제 전역 설정과 유효 정책을 확인했을 때만 표시합니다. 관측 자료나 모드가 누락되면 ‘정책 확인 불가’로 보여 줍니다. `dry_run=0` 하나로 자동 조치 가능 여부를 추측하지 않습니다.
- 워커는 자동 조치를 끈 상태에서도 `type=worker`, `mode=observe`와 현재 세대에 맞는 VM·클러스터·Node UID 연결을 지정해야 합니다. 읽기 전용 Lease 공급자를 별도로 구성합니다. 일반 VM의 기본 관측 모드만으로 워커 식별과 Lease 수집이 시작되지는 않습니다. 운영 클러스터 연결을 확인하지 못했다면 ‘워커 연동 미구성’으로 표시합니다.
- 현행 `vm.decision.details.final`이 판정 원본입니다. `result=ok`는 이벤트 처리 결과입니다. 같은 표본의 `vm.activity`와 결합합니다. `vm.operation_guard`에서 조기 반환하면 `vm.decision`이 없어도 보호 또는 작업 조회 불명으로 전달합니다. `scope=focus` 중간 활동 표본은 최종 판정을 덮지 않습니다.
- 최소 생산자 보완안은 명령 종류, 실행 범위, 표본 ID, 검증된 VM UUID, 유효 모드와 정제된 신호 사유를 판정·보호 이벤트에 일관되게 싣는 것입니다. UUID를 확정하지 못하면 호스트 수집 오류로 남깁니다. VM 이름만으로 연결하지 않습니다.
- 운영 현재 상태에는 등록된 정기 `scan`의 자료만 사용합니다. CLI `check`, 별도 `--dry-run`, 작업 시험 및 재생 로그는 분리합니다. 시험용 dry-run을 운영 정기 작업으로 지정하는 경우 별도 출처로 명시합니다. 기존 `replay`는 사후 검토에 사용하며 활동 표본의 원문을 대체하지 않습니다.

### 4.2 Mold Agent와 관리 서버

1. Agent는 지정한 이벤트 로그만 읽고 로컬에서 정규화합니다. 파일 회전, 부분 행, 중복과 읽기 실패를 처리합니다. 원문 로그 전체, 셸 명령, 환경 변수, 인증정보, 덤프를 전송하지 않습니다.
2. 관리 서버가 현행 Guest Network 정기 수집 구조와 `AgentManager.send` 경로를 활용합니다. 새 내부 읽기 전용 메시지 `GetVmObservationBatchCommand/Answer`를 제안합니다. FTCTL의 현재 호스트 이벤트 조회 방식을 참고하되 한 번에 호스트 한 대의 변경 건을 가져옵니다. VM마다 `virsh`나 QMP·QGA를 재호출하지 않습니다.
3. 전원 동기화용 `HostVmStateReportEntry`, 호스트 health check, HA 판단 경로에 관측 판정을 쓰지 않습니다. 수집 작업은 별도 제한된 실행 큐에서 수행하고 호스트당 동시 1개, 시간 초과 시 다음 주기에 재시도합니다. 여러 관리 서버에서 같은 호스트를 동시에 수집하지 않도록 기존 호스트 소유권 또는 분산 잠금을 사용합니다.
4. Agent는 현재 요약과 미확인 상태 전이를 구분해 보관합니다. 관리 서버가 반영한 연속 순번까지 다음 조회에서 확인합니다. 실패 시 같은 묶음을 재전달합니다. 재시작·회전으로 연속성을 복원할 수 없으면 전체 최신 요약을 다시 받고 유실 구간을 표시합니다. 누락된 기간을 정상으로 보간하지 않습니다.
5. 관리 서버는 인증된 송신 호스트, VM UUID, 현재 배치, 호스트 부팅 세대, QEMU 실행 세대를 대조합니다. 이주·재기동·소유권 변경 시 기존 현재값을 무효화하고 새 표본을 기다립니다. 기존 사건을 새 세대와 자동 결합하지 않습니다. 송신자 `seq`는 프로세스 내부 값이므로 호스트 공통 순번으로 사용하지 않습니다.
6. ‘14회 중 13회’ 같은 수치는 Agent가 같은 실행 세대·정책·사건의 완전한 판정만 집계해 관측 구간, 표본 수, 실제 갱신 수, 미확인 수를 함께 전달할 때 표시합니다. 중간 표본과 동일 이벤트 재전송은 제외합니다. 로그 유실로 분모가 불명확하면 비율을 표시하지 않습니다.

**조정 가능한 설계 초깃값**　호스트 일괄 조회 30초, 한 번에 최대 100건 또는 256KiB, 다음 페이지는 별도 요청으로 처리합니다. 자료 만료 기준은 실제 VM 관측 주기 2회와 전달 여유 1회입니다. 예를 들어 60초 관측·30초 수집이면 150초입니다. Agent는 표본의 호스트 단조 시각 기준 나이를 함께 보내고, 관리 서버는 수신 이후 경과 시간을 더합니다. 같은 자료 재수신은 만료를 연장하지 않습니다. API 연결 끊김이 확인되면 즉시 수집 경고를 표시합니다. 이 시간은 hangctl의 정지 판정 기준과 별개입니다.

## 5. 저장 및 API 변경안

### VM 조회

현행 `VMDetails.guestnetwork`와 목록 일괄 병합 방식을 따라 새 선택값 `details=observation`과 `UserVmResponse.observation`을 제안합니다. `listVirtualMachines`와 `listVirtualMachinesMetrics` 양쪽에서 같은 결과를 보장합니다. 기존 목록 요청에는 선택값을 추가하고 상세 재조회는 기존 `id`와 프로젝트 범위를 사용합니다. 서버가 지원 기능을 알린 경우에만 신규 선택값을 전송합니다. 요청에서 명시한 all과 목록 기본값 때문에 내부적으로 확장된 all을 구별합니다. 세부 항목을 생략하거나 건수만 요청한 경우 관측 조회를 추가하지 않습니다. 일반 목록과 all,stats를 사용하는 메트릭 목록 양쪽을 검증합니다. 기본안에 별도 공개 조회·전원 명령을 추가하지 않습니다.

| 값 | 의미 |
| --- | --- |
| `availability`, `observedat`, `receivedat`, `ageSec` | 사용 가능, 미지원, 첫 관측 대기, 만료, 중단, 대상 아님을 구분합니다. |
| `decision`, `reason`, `effectiveMode`, `incidentRef` | 판정 코드, 사유, 유효 모드, 외부에 노출 가능한 사건 참조입니다. |
| `qmp`, `execution` | 결과, 지연, 실패 수, QMP 경과, 실행 정지 경과, 확인 기준·횟수입니다. |
| `network`, `disk`, `guest`, `worker`, `shared`, `protection` | 각 신호의 상태·유효성·관측 간격·정제된 사유입니다. 미관측 값은 null과 사유를 사용합니다. |

목록은 현재 페이지에 속한 VM의 요약만 한 번에 읽습니다. 상세 화면에서는 신호 근거를 추가로 제공합니다. ‘새로고침’은 관리 서버가 보관 중인 최신 자료를 다시 읽습니다. 사용자가 화면을 열 때 호스트에 신규 진단을 실행하지 않습니다. 전역 권한, VM 소유 계정·프로젝트·도메인과 현재 접근권한을 응답마다 검사합니다. 관리자 전용 원인과 내부 식별자는 서버에서 제거합니다.

### 저장 경계

- 이력은 기존 Mold 이벤트와 코멘트에 남깁니다. 모든 샘플을 이벤트로 저장하지 않습니다. 장기 CPU·I/O 그래프는 기존 메트릭 보존 정책을 따릅니다.
- 최신 요약은 Guest Network처럼 시스템이 관리하는 전용 저장소를 권장합니다. 사용자가 수정할 수 있는 태그·커스텀 상세 키는 판정 원본으로 쓰지 않습니다. 기본안은 **신규 테이블 1개**입니다. 아래 명칭은 설계 예시이며 DDL은 적용하지 않았습니다.
- `vm_observation_current`에는 `vm_id`(PK), `host_id`, `placement_revision`, `boot_id`, `generation_hash`, `source_epoch`, `last_seq`, `last_event_id`, `incident_ref`, `decision`, `availability`, `observed_at`, `received_at`, `age_at_receive_ms`, `payload_json`(정제된 요약, 최대 8KiB)을 둡니다. JSON 요약에 마지막 경고 단계와 연속된 정상·이상 표본 수, 전이 키, 유실 표시를 함께 둡니다. VM당 한 행을 유지하고 VM 영구 삭제 시 함께 정리합니다.
- 호스트 전달용 순번은 Agent가 원본 순번과 별도로 부여합니다. 같은 호스트·부팅·수집 세대에서 VM별 마지막 순번 이하인 재전송은 무시합니다. 같은 묶음 안의 전이는 순서대로 처리하고, 현재값과 전이 이벤트의 DB 반영이 끝난 뒤에만 확인합니다. 세대가 바뀌면 현재 호스트와 새 배치를 다시 검증하고 전체 최신값부터 시작합니다. Agent의 임시 대기열은 크기와 기간을 제한합니다.
- 기존 단일 이벤트 저장만으로 먼저 알림을 제공할 수도 있습니다. 이 경우 ‘마지막 발생 이력’으로만 표시하고 최신 상태, 정상 전환, 수집 중단 판단은 최신 요약 기능을 갖춘 뒤 제공합니다.

### 다중 관리 서버와 재전송 경계

- 호스트 소유권과 임대 세대를 검증합니다. 동시에 두 서버가 같은 페이지를 받더라도 DB 반영 직전에 소유권을 다시 확인합니다. 수집기는 전원 동기화나 Agent heartbeat의 성공 여부에 영향을 주지 않습니다.
- Agent가 가장 이른 미확인 페이지를 보존합니다. 관리 서버는 동일 수집 세대의 페이지를 순서대로 처리하고 해당 페이지의 모든 VM 변경과 전이 이벤트가 커밋된 뒤 끝 순번을 확인합니다. 서로 다른 VM의 마지막 순번 중 최댓값으로 확인하지 않습니다.
- DB 반영 후 확인 응답이 유실되면 같은 자료를 다시 받습니다. VM 행 잠금과 마지막 반영 순번으로 중복 기록을 차단합니다. 삭제되거나 배치가 달라진 VM은 적용하지 않고 사유를 집계합니다. 외부 이벤트 버스의 재전송은 소비자에서 전이 키로 구분합니다.

## 6. 이벤트와 사용자의 조치

아래 이벤트 유형은 신규 제안입니다. 기존 FTCTL의 `ActionEventUtils` 방식처럼 시스템 사용자와 VM 소유 계정, 내부 VM ID, `ApiCommandResourceType.VirtualMachine`으로 기록합니다. UI에서는 VM UUID와 `resourcetype=VirtualMachine`으로 조회합니다. 이벤트 텍스트는 해당 VM 사용자에게 공개할 수 있는 요약만 사용합니다.

| 이벤트 | 수준 | 기록 기준 |
| --- | --- | --- |
| `VM.OBSERVATION.DEGRADED` | WARN | 응답 지연·게스트 응답 이상이 연속 2회 확인된 시점에 한 번 기록합니다. 첫 표본은 즉시 화면에 표시합니다. |
| `VM.OBSERVATION.ATTENTION` | WARN | 정지 의심 또는 공통 경로 이상으로 상태가 변경됐을 때 기록합니다. |
| `VM.OBSERVATION.STOP.DETECTED` | ERROR | 정지 근거가 충족된 시점에 한 번 기록합니다. 전원 변경 작업은 생성하지 않습니다. |
| `VM.OBSERVATION.STALE` | WARN | 기존에 수집하던 VM 자료가 만료된 시점에 한 번 기록합니다. 공통 호스트 단절은 관리자에게 묶어 표시합니다. |
| `VM.OBSERVATION.RESUMED` | INFO | 신선한 표본 수신이 재개됨을 기록합니다. VM의 정상 여부는 새 판정에 따릅니다. |
| `VM.OBSERVATION.CLEARED` | INFO | 동일 실행 세대에서 기존 이상 신호가 해소되고 연속 2회 유효한 정상 표본이 확인되면 기록합니다. |

위 2회 기준은 화면 이벤트를 줄이기 위한 제안값입니다. 판정기의 시간·확인 횟수를 바꾸지 않습니다. 같은 사건의 반복 표본은 최신 시각과 수치만 갱신합니다. 경고가 더 심해지면 즉시 기록합니다. 보호 작업 중이거나 근거가 사라졌을 때는 정상 해제하지 않습니다. 첫 기준값 수집, 미지원 대상, 의도된 정지는 수집 장애로 알리지 않습니다. 실행 세대 교체 시 과거 사건에는 ‘세대 변경’으로 종료 사유를 남기고 새 실행 상태를 확인합니다.

### 동일 사건의 기록 예시

| 기록 주체 | 위치 | 사용자에게 보이는 문구 |
| --- | --- | --- |
| 시스템 | VM 이벤트 · WARN | [A17] QMP 응답이 지연됩니다. VM 발신과 게스트 응답을 확인했습니다. 전원 작업은 요청되지 않았습니다. |
| 사용자 | VM 코멘트 | [A17] 서비스 응답과 다른 워커 상태를 확인했습니다. 현재 전원 상태를 유지하고 5분 뒤 다시 확인하겠습니다. |
| 시스템 | VM 이벤트 · INFO | [A17] QMP 정상 응답이 두 차례 확인되어 경고를 해제했습니다. |

표시용 사건 번호는 VM 범위에서 충돌을 피하도록 발급합니다. 위 5분은 예시 담당자가 정한 점검 시각입니다. 코멘트 저장이나 이벤트 보관 처리로 타이머·복구 작업이 생성되지 않습니다.

### 수동 조치의 경계

| 사용자 판단 | Mold에서 제공할 동작 |
| --- | --- |
| 서비스가 정상이고 VM 발신이 계속됨 | 관측을 유지합니다. 필요한 경우 메트릭·Wall과 동시 작업 이력을 대조합니다. |
| 모니터링 공백 또는 공유 경로 이상 | 운영 담당자에게 관측 시각과 사건 번호를 전달합니다. VM 전원 동작을 기본 선택하지 않습니다. |
| 실제 서비스 장애가 의심됨 | 콘솔과 서비스, Kubernetes Ready·Lease, 다른 워커 수용 여력과 작업 보호를 확인합니다. 필요한 경우 권한자가 별도 절차로 워크로드를 이동합니다. |
| 재시작 또는 정지 결정 | 기존 메뉴로 이동합니다. 대상과 현재 상태·권한·보호 작업을 다시 확인하고 사용자에게 영향을 명시한 뒤 확인을 받습니다. |
| 작업 시간 초과 또는 Backend 확인 불가 | 작업 상태는 ‘결과 확인 필요’로 표시합니다. 중복 요청이나 자동 시작을 수행하지 않습니다. 원 프로세스 종료와 기존 HA 작업 여부를 관리자가 대조합니다. |

**기존 정지 메뉴의 주의점**　검토한 KVM 구현은 일반 정지 요청도 종료 대기 시간 초과 시 강제 전원 차단을 시도할 수 있습니다. 별도의 강제 정지 옵션은 백엔드에 명령을 전달하지 못해도 관리 상태가 Stopped로 표시될 수 있습니다. 따라서 ‘일반 정지이므로 데이터 손실 없음’이나 ‘Stopped이므로 실제 종료 완료’라는 안내는 금지합니다. 확인 창에는 해당 위험을 명시합니다. 강제 옵션은 기본 해제하며 기존 권한을 확대하지 않습니다. 사용자가 강제 전환을 별도로 승인해야 하는 운영 정책이라면 기존 정지 API만으로 보장할 수 없으므로 별도 설계가 필요합니다.

확인 창을 연 뒤 VM 배치·실행 세대·보호 상태·전원 상태가 바뀌면 이전 판단을 폐기하고 다시 확인합니다. 화면 재조회만으로 제출 시점의 경합이 사라지지는 않습니다. 기존 서버 실행 시점의 권한·작업 보호를 유지합니다. 기존 일괄 작업에도 대상별 영향을 표시하며 관측 결과를 이용한 자동 선택은 허용하지 않습니다. 해당 연동에서 제공하는 바로가기는 기존 API에 대한 권한을 그대로 사용하고, 권한이 없는 사용자는 조회·허용된 코멘트까지만 이용합니다. 사용자의 코멘트와 전원 작업은 실제 요청자 계정으로 기록합니다. 사건 번호를 코멘트에 첨부할 수 있으나 사용자 작업을 단순 시간 근접만으로 장애의 원인이나 복구 결과로 확정하지 않습니다.

## 7. 단계별 검증 및 도입

1. **격리 시험 환경**　출처가 다른 JSONL, 보호 중 조기 반환, 중복·역순·회전, 이주 및 사용자 변경을 재생합니다. 기존 VM과 자동 조치 경로에 영향을 주지 않는지 확인합니다.
2. **상세 및 이벤트 시범 적용**　허용 호스트에서만 수집을 켭니다. 사용자·프로젝트별 표시 범위, 권한 없는 계정의 작업 차단, 메뉴 확인 단계 및 감사 이벤트를 검증합니다.
3. **운영 관측 확대**　정상 VM의 목록 조회량, 수집 지연·누락, 오경보 수와 운영팀의 대응 기록을 확인하고 확대합니다. 이번 설계의 종료 조건은 관측·인계 체계의 검증입니다. 자동 복구 전환은 포함하지 않습니다.

| 인수 시험 | 기대 결과 |
| --- | --- |
| QMP 130초 무응답, 발신과 QGA·Lease 지속 | 전원 Running 유지, 응답 지연 표시, 정지 누적 0초, 경고 중복 없음 |
| Wall만 중단 / hangctl만 중단 / Agent 단절 | 세 경우를 구별합니다. 신호가 없던 구간의 값은 0으로 채우지 않습니다. |
| 백업·이주·FT·관리자 일시정지, domjobinfo 불명 | 보호 중 또는 판단 근거 부족으로 표시하고 정상 해제로 덮지 않습니다. |
| 수집 중 재기동, host 이동, 같은 이름의 VM 재사용 | 과거 표본이 새 VM·새 세대에 연결되지 않습니다. |
| 정지 근거 충족, 사용자 응답 없음 | 경고는 유지되고 관측 연동에서 발생한 전원 API·덤프·신호 호출은 모두 0건입니다. |
| 요청 취소, 권한 부족, 대상 변경 | 사용자 작업 제출 0건입니다. 확인과 별도 권한 검사를 통과한 요청만 제출됩니다. |
| 수동 정지 시간 초과, 뒤늦은 종료, 외부 HA 수행 | 작업 결과·실제 전원·서비스 회복이 분리되고 중복 조치가 없습니다. |
| 관리 서버 2대, 큐 재전달, 로그 회전, 이벤트 저장 오류 | 중복 사건 없이 재수집되거나 유실을 명시합니다. VM 전원 동기화와 Agent heartbeat를 지연시키지 않습니다. |

**롤백**　신규 수집과 UI 노출을 각각 끕니다. 기존 이벤트·코멘트·감사 이력은 보존합니다. 구버전 Agent에는 새 조회 명령을 보내지 않습니다. 관측 연동을 꺼도 hangctl의 자동 조치가 다시 활성화되지 않도록 설정을 독립적으로 유지합니다.

## 8. 설계 근거

Mold는 Upstream `ablestack-europa`의 `93c28c5ad0f`, hangctl은 PR #156의 `7cdb52b` 기준입니다. 신규 필드·테이블·이벤트·조정값은 제안 사항입니다. 운영 배포본의 버전과 개별 역할별 API 허용 범위는 적용 전 대조해야 합니다.

- [Mold 가상머신 상세, 메트릭, 이벤트 및 코멘트](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/ui/src/views/compute/InstanceTab.vue#L27-L137) · [기존 전원 작업과 권한](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/ui/src/config/section/compute.js#L231-L288)
- [기존 VM 목록 일괄 요약](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/server/src/main/java/com/cloud/api/query/QueryManagerImpl.java#L1346-L1379) · [Guest Network의 접근 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/server/src/main/java/com/cloud/vm/guestnetwork/VmGuestNetworkApiServiceImpl.java#L89-L110)
- [FTCTL 호스트 이벤트 조회](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/plugins/integrations/ftctl-service/src/main/java/com/cloud/ftctl/FtctlServiceImpl.java#L7081-L7095) · [VM 이벤트 기록](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/plugins/integrations/ftctl-service/src/main/java/com/cloud/ftctl/FtctlServiceImpl.java#L7452-L7462)
- [일반 정지의 시간 초과 경로](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/LibvirtComputingResource.java#L5853-L5860) · [강제 정지 API의 의미](https://github.com/ablecloud-team/ablestack-cloud/blob/93c28c5ad0f4bdc6e347a3c81fe09c5995d5c3df/api/src/main/java/org/apache/cloudstack/api/command/user/vm/StopVMCmd.java#L50-L58)
- [hangctl 이벤트와 재생 규격](https://github.com/dhslove/ablestack-qemu-exec-tools/blob/7cdb52b7a55b2708ec61cb877bcc21c426b57776/docs/hangctl/ablestack_vm_hangctl_events.md) · [격리 환경의 실증 결과](https://github.com/dhslove/ablestack-qemu-exec-tools/blob/7cdb52b7a55b2708ec61cb877bcc21c426b57776/docs/hangctl/hangctl-155-validation.md)
