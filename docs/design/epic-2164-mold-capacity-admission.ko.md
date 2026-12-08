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

# Mold 할당량·실사용량 기반 배치 정책

[Epic #2164](https://github.com/ablecloud-team/ablestack-cloud/issues/2164) · Europa · 2026-12-08 KST

## 운영자 선택

| 전역 설정 값 | VM 배치의 CPU·메모리 기준 | 1차 스토리지 작업 기준 |
| --- | --- | --- |
| `allocated` · 할당량 기준 | 기존 할당·예약 및 물리 용량에 계수를 적용한 한도와 클러스터 할당 Threshold | 기존 풀 실사용률 검사와 할당량 검사 및 예외 설정 |
| `actual` · 실사용량 기준 · 기본값 | 대상 호스트와 클러스터의 실사용량, 시작 예상 수요, 진행 중 예약 및 운영 여유 | 풀의 실사용량, 요청이 새로 차지할 물리 공간, 진행 중 예약, 풀·백엔드의 쓰기 가능 용량 |

전역 설정 키는 `capacity.admission.mode`다. 신규 설치와 기본값 재설정에는 `actual`을 적용한다. 업그레이드 시 이미 저장된 값은 유지하며 루트 관리자가 설정을 변경할 수 있다. 변경은 이후 배치 요청부터 적용한다. 작업이 이미 예약을 획득했다면 그 작업은 기록된 정책과 설정 세대로 마무리하고, 재시도에서 후보를 바꾸면 최신 설정을 평가한다. 되돌리면 이후 요청부터 기존 정책으로 판정한다. 초기에 큰 부하를 허용하기 전에 같은 요청에서 두 판정 결과를 관찰 모드로 수집한다.

두 모드에서 계정·프로젝트·도메인 한도 및 청구, CPU/vCPU·메모리·디스크 오퍼링과 보장, 태그·어피니티·GPU·IOPS·접근성·호스트/풀 상태 제약을 적용한다. 할당량 원장은 실사용량 모드에서도 유지한다. 계수는 기존 할당량 모드의 정책과 기존 하이퍼바이저의 최소 자원 계산에 쓰인다. 실사용량 Threshold의 분모에는 물리 또는 백엔드에서 실제로 사용할 수 있는 용량을 쓴다.

첫 적용 범위는 KVM 사용자 VM 생성(즉시 시작 포함)과 시작, 1차 스토리지 볼륨 생성·사용 가능 상태로 전환·확장이다. 정지 상태만 생성하는 VM은 계정 한도와 메타데이터·준비 단계에서 실제 만드는 디스크를 검사하고, CPU·메모리는 시작 시 검사한다. 기존 ROOT/DATA 볼륨의 풀을 시작 요청이 재사용하더라도 접근성·풀 건강 상태·기동 쓰기 여유를 계산한다. 마이그레이션·복제·가져오기·컴퓨트 리사이즈·시스템 VM·HA/DR 복구와 특수 오퍼링은 기존 정책을 적용하며, 동일 자원을 쓰는 진행 작업이 예약/사용량에 포함되는지 통합 검증에서 확인한다. 측정 계약을 충족한 KVM 호스트와 GFS2·RBD·KVM 로컬 풀부터 적용한다.

## 현재 구현

기준은 `ablestack-europa`의 `d258f5b41cc621c09c69ab8c798024b84fdb573f`다.

- `FirstFitPlanner`는 요청 사양을 받아 할당 원장으로 클러스터 목록을 만든 뒤 CPU·메모리 할당 Threshold를 적용한다. `CapacityManagerImpl`은 호스트의 할당·예약과 계수 적용 용량을 비교하고, 이전 호스트에는 예약 우선 경로가 있다. 실사용량 모드에는 후보 조회부터 정책을 적용해야 할당량 사전 필터가 후보를 버리지 않는다. [클러스터 플래너](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/deploy/FirstFitPlanner.java#L351-L426) · [호스트 용량 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/capacity/CapacityManagerImpl.java#L444-L525) · [이전 호스트 경로](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/deploy/DeploymentPlanningManagerImpl.java#L500-L528)
- 스토리지는 이미 두 가지 검사를 한다. 여러 볼륨을 받는 경로는 현재 실사용률을 먼저 검사하고, 템플릿과 요청량을 더한 할당률을 검사한다. 바이트 크기만 받는 오버로드는 할당량 검사를 직접 호출하며, 크기 0은 바로 통과한다. 모드 도입 시 생성·연결 시 실제 할당·확장·부팅의 경로를 작업 종류로 식별하고 각 경로의 검사를 명시한다. [풀 실사용량](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/storage/StorageManagerImpl.java#L3472-L3511) · [볼륨과 확장 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/storage/StorageManagerImpl.java#L3579-L3673) · [계수와 할당 Threshold](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/storage/StorageManagerImpl.java#L3734-L3803)
- KVM 에이전트는 호스트 CPU와 메모리 통계를 보고한다. 현재 KVM 메모리 수집은 `MemFree + Cached + Buffers`를 사용하므로 기존 API의 `memoryused`와 Linux `MemAvailable`로 계산한 사용량을 직접 비교하면 값이 다르다. 배치 전용 통계는 수집 시각과 출처, 유효 여부를 포함해야 한다. [호스트 통계 수신](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/server/src/main/java/com/cloud/server/StatsCollector.java#L696-L715) · [KVM 통계 응답](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/wrapper/LibvirtGetHostStatsCommandWrapper.java#L34-L47) · [KVM 메모리 집계](https://github.com/ablecloud-team/ablestack-cloud/blob/d258f5b41cc621c09c69ab8c798024b84fdb573f/plugins/hypervisors/kvm/src/main/java/org/apache/cloudstack/utils/linux/MemStat.java#L26-L59)

## 실사용량 판정

### 지표, Threshold 및 후보 선택

판정 입력은 자원 ID와 공유 실패 영역, 물리/유효 총량, 실사용량, 표본 시각, 수집 구간, 출처, 사용 가능 상태다. 에이전트 재연결·호스트 세대 변경·수치 초기화는 이전 표본을 무효화한다. 백분율과 단위는 수집 경계에서 정규화하고, 원본 단위는 진단에 남긴다.

`예상 사용량 = 최근 유효 사용량 + 아직 표본에 반영되지 않은 예약·보장량 + 요청 증가분`으로 계산한다. 물리 총량에 차단 Threshold를 곱한 값과 운영 예비량을 제외한 물리 총량 중 작은 값을 한도로 사용한다. 지원 대상에서 표본이 없거나 만료되면 제한 시간 안에 재수집하고, 재수집 실패 시 해당 후보를 제외한다. 초깃값은 정상 수집 주기 두 번 이내를 유효 시간으로 제안한다. 지원 대상 밖에서는 적용된 기존 정책과 사유를 알린다.

| 범위 | 입력과 계산 |
| --- | --- |
| 호스트 CPU | 온라인 논리 CPU의 일관된 용량 단위에 최근 유효 구간의 사용률을 적용한다. 시작 수요는 오퍼링의 vCPU·속도를 같은 단위로 보수적으로 환산하는 것부터 시작한다. 하이퍼스레딩, 호스트별 주파수, 전용 CPU·최소 보장 호환성은 후보 적격성에서 따로 검사한다. |
| 호스트 메모리 | `MemTotal - MemAvailable`에 VM 요청 RAM, QEMU/Agent 여유와 아직 상주하지 않은 보장량을 반영한다. VM별 상주량으로 이미 반영된 보장분을 식별하며, 확인할 수 없는 보장량은 보수적으로 예약한다. Hugepage, 고정 메모리, 스왑·메모리 압박은 별도 적격성·차단 근거로 다룬다. |
| 클러스터 | 배치 가능한 호스트의 사용량·용량을 자원별로 합산해 예상 사용률을 계산한다. 호스트별 퍼센트의 단순 평균을 사용하면 용량이 다른 호스트의 기여도가 왜곡된다. 유효 표본을 가진 호스트 집합을 분자·분모에 동일하게 쓰고, 요청을 수용할 개별 호스트와 풀도 함께 찾아야 한다. |
| GFS2 및 KVM 로컬 풀 | 파일시스템 쓰기 여유와 실제 할당 바이트를 사용한다. GFS2 공유 풀은 여러 호스트에서 보이더라도 한 번 집계하고, 로컬 볼륨은 선택한 풀의 소유 호스트로 제한한다. |
| Ceph RBD 풀 | 논리 사용량·쓰기 가능 여유, 풀 바이트 quota와 CRUSH/OSD `nearfull`·`backfillfull`·`full`·건강 상태를 결합한다. 동일 CRUSH 자원을 공유하는 풀은 공통 예약을 반영한다. Ceph의 복제 적용 `bytes_used`와 `stored` 및 `max_avail`은 단위를 맞춘 뒤 비교한다. |
| 요청의 스토리지 증가분 | 기존 디스크 재사용은 논리 크기를 다시 더하지 않고 기동 쓰기 여유를 평가한다. Full·사전할당·복사는 요청 바이트, 메타데이터 및 템플릿/복사 임시 공간을 반영한다. 씬은 검증된 초기 쓰기/메타데이터 수요와 성장 여유, 확장은 추가 공간과 할당 정책을 반영한다. 계산에 필요한 입력을 확보하기 전에는 보수적으로 상한을 사용한다. |

글로벌 기본값과 기존에 적용 가능한 범위별 설정 체계를 활용한다. CPU·메모리 실사용 차단 Threshold는 할당 Threshold와 별도 키를 두고, 호스트의 차단 기준과 클러스터 기준을 화면에서 구분한다. 실사용 차단 기본값은 CPU·메모리 85%를 시작점으로 제안하며 실부하 검증 후 확정한다. 스토리지 실사용 차단은 기존 `pool.storage.capacity.disablethreshold`와 풀 우선 설정을 재사용하되, 실사용 모드에서는 요청 후 예상치도 적용한다. 알림 임계치는 차단값 이내에서 별도 관리하며 주기적 관측, 회복 구간과 중복 알림 억제를 적용한다.

### 최종 확인과 동시 작업

후보 검색과 최종 실행에서 같은 판정 로직을 호출한다. 자동 배치, 사용자 지정 호스트/풀 및 이전 호스트 재사용은 기존 접근성·정책 제약과 함께 동일한 물리 검사 결과를 사용한다. 사용량 모드에서는 예약 성공과 에이전트 실행 사이에 표본이 만료됐거나 후보 상태가 바뀌면 제한 시간 내 재검사한다.

VM 또는 볼륨 작업 ID로 멱등 예약을 관리 DB에 기록한다. 클러스터·호스트·공유 풀 순으로 고정된 락 순서를 사용해 두 관리 서버가 같은 여유를 소비하는 일을 막는다. DB 잠금은 예약 갱신 트랜잭션에 한정한다. 장시간 에이전트 작업 중에는 예약을 추적하고, 성공 후에는 표본 수집 시점과 에이전트/볼륨 상태를 대조해 이미 반영된 예약을 정리한다. 실패·취소·관리 서버 재시작·응답 유실 시 작업 ID와 VM/볼륨 상태를 대조해서 해제 또는 유지한다. 만료 시간만으로 실행 중 예약이 풀리지 않는지 검증한다.

### Mold 화면과 API

- 글로벌 설정은 두 값을 선택할 수 있게 하고, 적용 대상과 현재 유효한 Threshold를 설명한다.
- 클러스터·호스트·스토리지·대시보드는 물리 총량, 실사용, 논리 할당·예약, 계수 적용 할당 한도 및 이번 배치의 예상 증가분을 구분한다. 퍼센트 옆의 분모와 통계 최신 시각을 확인할 수 있게 한다. 기존 API 필드의 의미는 유지하고 신규 정보는 명시적 필드에 추가한다.
- VM·볼륨 생성 검토와 작업 결과에서 적용된 기준, 부족한 자원 범위·필요량·남은 양, 표본 지연 여부와 변경 가능한 조건을 표시한다. 후보별 상세 수치와 인프라 식별자는 관리자 권한을 따른다. 표본 만료, 실사용 Threshold 초과, 백엔드 쓰기 여유 부족, 계정 한도 초과를 각각 식별할 수 있게 한다.
- 실제 동작과 일치하는 한글·영어 라벨, VM 메뉴의 기존 공통 패턴, 라이트·다크 테마를 검증한다.

## 31·32번 읽기 전용 기준선

현장 표기는 31·32다. 두 사이트의 대상 KVM 클러스터 내부 ID는 각각 1이며 각 3개 Routing 호스트가 `Up/Enabled`였다. 2026-12-08 18:43–18:46 KST에 Mold 관리 DB의 `op_host_capacity`, `storage_pool`, 글로벌/풀 설정과 호스트 원본 지표를 조회했다. CPU·메모리 할당량은 계수 1.0에 예약 0인 관측값이다. CPU·스토리지 통계 수집 주기는 60초였으며 두 사이트의 CPU·메모리 할당 차단 Threshold는 85%였다.

| 사이트 / 호스트 | CPU 실측 범위 | CPU 할당률 | 메모리 실측 범위 | 메모리 할당률 |
| --- | ---: | ---: | ---: | ---: |
| 31 / 1 | 12.01–15.72% | 28.26% | 20.12–20.13% | 18.91% |
| 31 / 2 | 24.33–29.80% | 27.34% | 17.36–17.38% | 17.12% |
| 31 / 3 | 12.67–14.76% | 26.82% | 15.16–15.17% | 16.12% |
| 32 / 1 | 3.34–5.93% | 33.24% | 38.32–38.34% | 17.39% |
| 32 / 2 | 4.88–6.18% | 54.07% | 37.14–37.20% | 27.78% |
| 32 / 3 | 4.47–5.71% | 19.72% | 28.14–28.53% | 9.99% |

CPU는 각 호스트에서 `/proc/stat`의 5초 차분 세 번으로 계산한 busy 범위이며 idle과 iowait를 제외했다. 메모리는 같은 표본에서 `(MemTotal - MemAvailable) / MemTotal`을 사용했다. DB의 CPU 할당률은 할당 MHz / 호스트 총 MHz, 메모리 할당률은 할당 바이트 / 호스트 총 바이트다. 31번 Mold API에서 별도 시각의 CPU 실사용 14.19%, 27.33%, 13.85%를 확인했다. 32번은 최초에 호스트 원본 지표와 관리 DB로 비교했다. 이어 31번에서 검증한 동일 계정으로 32번 Mold에 로그인해 Routing 호스트 3대와 스토리지 풀 5개를 조회했다. 32번 Mold에서 확인한 호스트별 CPU 실사용률은 3.81%, 5.28%, 5.24%였으며 RBD Primary의 실사용률은 13.63%였다. 짧은 실측 범위는 차이를 설명하는 자료이며 운영 임계치는 부하 실험에서 검증한다.

| 1차 스토리지 | Mold 사용량 / 총량 | 실사용률 / 차단 | 할당량 / 계수 적용 총량 | 할당률 / 차단 |
| --- | --- | --- | --- | --- |
| 31 · GFS2 Primary | 22,692,117,753,856 / 23,998,409,687,040 B | 94.56% / 85% | 18,012,164,273,040 / 47,996,819,374,080 B | 37.53% / 100% |
| 32 · RBD Primary | 1,787,025,200,632 / 13,109,091,036,491 B | 13.63% / 85% | 10,408,928,739,328 / 13,109,302,586,699 B | 79.40% / 85% |

- 31번 GFS2는 `df -B1`에서도 공유 파일시스템 사용률 약 94.56%를 확인했다. 기존 스토리지 실사용 검사에서 이미 차단해야 하는 상태다. 같은 사이트의 호스트 로컬 풀 두 곳은 Mold API 기준 실제 사용률 **20.82% / 22.77%**, 논리 할당량은 물리 총량 대비 **132.71% / 158.41%**였다. 화면에서 두 분모의 뜻을 구분해야 하는 실제 사례다.
- 32번 Ceph `rbd`의 `ceph df`는 논리 저장 **1,808,748,571,979 B**, 복제 등을 반영한 `bytes_used` **2,861,800,929,942 B**, `max_avail` **11,300,289,642,496 B**였다. Mold와 Ceph 수집 시각·분모가 달라 사용률을 그대로 등치할 수 없다. 여러 RBD 풀이 같은 백엔드 여유를 소비하는 경우도 검증한다.
- 양 사이트에 GFS2/RBD 주 풀 외 로컬 풀과 추가 RBD 풀이 있다. 표에서 주 풀을 사용한 이유는 사이트별 대표 차단/여유 사례를 비교하기 위해서다. 이 기준선에서 작업 모드·임계치 변경, VM 기동, 부하 주입 또는 볼륨 생성은 수행하지 않았다.

### GFS2 사용량 후속 조사

18:55 KST에 31번 GFS2는 **20.68 / 21.83 TiB(94.73%)**를 사용했다. 파일의 할당 블록을 대조한 결과 `.ftctl-dr-checkpoints`가 약 **16.41 TiB**였다. 그중 활성 DR 계획 하나가 **15.78 TiB**를 차지했다. 3개 호스트의 열린 파일을 확인했으며 삭제 후 열린 GFS2 파일은 관측되지 않았다. 볼륨과 템플릿 등을 집계하는 Mold의 논리 할당량은 이런 호스트 파일과 백업의 전체 점유량을 합산하는 지표와 범위가 다르고, 이 풀의 할당률 분모는 계수 2를 적용한다.

해당 DR 계획은 60초 복제와 보존 8개로 설정돼 있었다. 조사 시점에도 `NO_CHANGE` 사이클에서 독립 QCOW2 파일이 발행됐다. DR 엔진의 읽기 전용 미리보기는 보존 8개 설정으로 **6,297개, 약 15.76 TiB**를 정리 가능으로 분류했다. 자동 물리 정리는 해당 계획에서 비활성 상태였다. DR 수명주기 원인과 개선은 별도 과제에서 추적한다. [DR 체크포인트 보존 설계 #2166](https://github.com/ablecloud-team/ablestack-cloud/issues/2166)

## 우선순위와 인수 기준

| 순서 | 작업 | 완료 기준 |
| --- | --- | --- |
| P0-1 | 설정, 자료 계약 및 양쪽 정책 비교 | 기존 설치가 할당량 기준으로 시작하고 잘못된 설정값은 거부한다. 기간·단위·출처·만료와 관리 서버 간 설정 반영을 확인한다. 같은 요청의 할당량·실사용량 추정치를 비교할 수 있다. |
| P0-2 | 호스트·클러스터 판정 및 예약 | 자동 배치·지정 호스트·이전 호스트를 양 모드에서 비교한다. 할당 초과/실사용 여유에서는 실사용 기준이 배치할 수 있고, 실사용 포화에서는 해당 후보를 차단한다. 후보 제외, 병렬 시작, 재시도·취소·서버 재시작·에이전트 응답 유실을 검증한다. |
| P0-3 | 풀 기준과 예상 증가분 | GFS2·RBD·로컬에서 빈/저여유, 신규/기존, Full/씬, 확장, 템플릿 캐시 유무, 쓰기·성장 한도, RBD quota/공유 백엔드, 경계값과 지표 미지원·만료를 검증한다. 실패 뒤 볼륨 또는 예약의 잔류 여부를 점검한다. |
| P1-1 | Mold와 운영 가시성 | 모드 전환, 후보 제한 및 이유, 물리·실사용·할당·계수 적용 값의 표시를 API와 대조한다. 권한과 라이트·다크, 재시도와 경보를 검증한다. |
| P1-2 | 31·32번 통합 검증과 원복 | 전용 VM·풀에서 기존 기준과 실사용 기준을 같은 오퍼링으로 비교한다. KVM 에이전트와 풀 원본, 관리 서버 판정, Mold 작업 상태를 같은 작업 ID로 기록한다. 기존 VM/볼륨, 계정 한도, 시스템 VM·HA·DR 영향을 확인하고 설정을 되돌린다. |

실환경 실험은 두 사이트의 전용 테스트 자원에서 한다. 자원 고갈, 백엔드 건강 저하, 에이전트 버전 차이처럼 기존 워크로드에 영향을 줄 수 있는 실패 조건은 격리한 시험 대상 또는 재현 가능한 테스트로 먼저 검증한다. 최종 인수 자료에는 비교 조건, 예상·실제 결과, 테스트 대상과 커밋, 예약 회수 및 원복 결과를 남긴다.

## 변경 모듈 및 클러스터 검증

31번 GFS2와 32번 RBD Primary에서 각각 동일 오퍼링·동일 풀로 신규 VM과 기존 VM의 시작을 비교했다. 클러스터의 CPU 할당 임계치를 1%로 제한하면 할당량 모드는 배치를 차단하고 실사용량 모드는 VM을 실행했다. 실사용 호스트 CPU 임계치를 별도로 낮추면 지정 호스트는 `CAPACITY_ADMISSION_HOST_CPU_MHZ`로 시작을 거절했다. 두 사이트에 기존 모드로 복귀한 뒤 기존 VM의 재시작도 확인했다. [CPU 및 RAM 검증 #2172](https://github.com/ablecloud-team/ablestack-cloud/issues/2172)

관리자가 풀을 지정한 경우에도 선택 단계와 실행 단계에 같은 기준을 적용한다. 기존 볼륨 재사용과 신규 데이터 디스크의 수요는 분리하고, 여러 볼륨이 공유하는 풀과 Ceph 백엔드는 최종 실행 직전에 합산한다. 현장 검증의 작업 ID와 정리 결과는 이슈에 기록한다. [스토리지 검증 #2173](https://github.com/ablecloud-team/ablestack-cloud/issues/2173) · [31·32번 통합 검증 #2175](https://github.com/ablecloud-team/ablestack-cloud/issues/2175)
