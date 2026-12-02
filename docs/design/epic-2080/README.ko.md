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

# Epic #2080 구현 순서와 Mold UI 설계

[상위 Epic #2080](https://github.com/ablecloud-team/ablestack-cloud/issues/2080) · [Draft PR #2081](https://github.com/ablecloud-team/ablestack-cloud/pull/2081) · 제품 소스 기준 `41fe8b19a57`

## 리뷰 방법

현행 화면은 기준 커밋의 버튼, 필드, 활성화 조건을 재구성한 목업이다. 개선 화면의 호스트, 볼륨, 작업 상태와 수치는 검토용 예시다. 예시 상태를 바꾸면 정상, 미지원, 실패, 재확인 경로를 확인할 수 있다.

[목업 소스](mockup.html)는 Mold의 Vue 3과 Ant Design Vue 3.2.20으로 렌더링한다. 공통 `MoldDialog.vue`, 라이트·다크 테마 토큰, 실제 선택·표·상태 배지·알림·진행률 컴포넌트를 사용한다. 양쪽 대화상자를 같은 화면에 배치하는 레이아웃은 리뷰용이다.

설치된 `ui/node_modules`가 있는 저장소에서 아래 명령으로 독립 실행 파일을 생성해 브라우저에서 연다. 다른 `dhslove` 작업 트리의 의존성을 쓰는 경우 출력 파일 뒤에 그 작업 트리의 `ui` 경로를 넘길 수 있다.

```text
node docs/design/epic-2080/build.cjs <출력 경로>/epic-2080-mold-preview.html
```

## 목업 기준본 관리

- 최초 검토본 v1의 소스와 라이트·다크 비교 16장은 `4bd01bc53b303bf3c3d74b2a0c9b6a99ac54018d`를 가리키는 전용 보존 브랜치에 남겼다. [v1 기준본](https://github.com/dhslove/ablestack-cloud/tree/dhslove/epic-2080-ui-baseline-v1/docs/design/epic-2080)
- 기존 비교 이미지는 원래 경로를 유지한다. 새 화면과 상태는 별도 이름의 비교 이미지에 추가한다. 앞으로 변경할 때는 관련 이슈, 목업 커밋, 변경 이유, 새 캡처를 함께 기록한다. [기존 작업·이벤트·양방향 변환 보완 설계](vm-operation-review.ko.md)
- 최종 검토에서 하위 이슈별 목업과 구현 UI를 같은 화면 조건으로 대조한다. 기존 진입점, 기본값과 활성·비활성 이유, 진행 및 실패/중단 상태를 라이트·다크와 좁은 화면에서 확인한다. 목업 커밋, 제품 커밋, 비교 캡처, 차이와 이유를 이슈 또는 Epic PR에 남긴다.

## 구현 순서

| 순서 | 우선순위 | 작업 | 선행 작업 | 비교 화면 |
| --- | --- | --- | --- | --- |
| 1 | P0 | [#2082](https://github.com/ablecloud-team/ablestack-cloud/issues/2082) Europa 호스트 로컬 디스크 오퍼링 추가·복제 | — | [라이트](previews/offering.png) · [다크](previews/offering-dark.png) |
| 2 | P0 | [#2083](https://github.com/ablecloud-team/ablestack-cloud/issues/2083) 호스트 로컬 볼륨 실행·배치와 Mold 선택 화면 | [#2082](https://github.com/ablecloud-team/ablestack-cloud/issues/2082) | [라이트](previews/placement.png) · [다크](previews/placement-dark.png) |
| 3 | P1 | [#2084](https://github.com/ablecloud-team/ablestack-cloud/issues/2084) 정지 VM의 로컬·GFS2 교차 풀 Full 복제 | [#2083](https://github.com/ablecloud-team/ablestack-cloud/issues/2083) | [라이트](previews/clone.png) · [다크](previews/clone-dark.png) |
| 4 | P1 | [#2085](https://github.com/ablecloud-team/ablestack-cloud/issues/2085) 라이브 마이그레이션의 호스트·볼륨별 사전 검증 | [#2083](https://github.com/ablecloud-team/ablestack-cloud/issues/2083) | [라이트](previews/preflight.png) · [다크](previews/preflight-dark.png) |
| 5 | P1 | [#2086](https://github.com/ablecloud-team/ablestack-cloud/issues/2086) 호스트 간 라이브 스토리지 전송·전환·복구 | [#2085](https://github.com/ablecloud-team/ablestack-cloud/issues/2085) | [라이트](previews/live.png) · [다크](previews/live-dark.png) |
| 6 | P2 | [#2087](https://github.com/ablecloud-team/ablestack-cloud/issues/2087) 실행 중 VM의 스토리지 간 Full 복제 | [#2084](https://github.com/ablecloud-team/ablestack-cloud/issues/2084) | [라이트](previews/running-clone.png) · [다크](previews/running-clone-dark.png) |
| 7 | P2 | [#2088](https://github.com/ablecloud-team/ablestack-cloud/issues/2088) RBD 교차 풀 복제·라이브 이동의 지원 조합 확대 | [#2084](https://github.com/ablecloud-team/ablestack-cloud/issues/2084), [#2086](https://github.com/ablecloud-team/ablestack-cloud/issues/2086) | [라이트](previews/rbd.png) · [다크](previews/rbd-dark.png) |
| 8 | P2 | [#2089](https://github.com/ablecloud-team/ablestack-cloud/issues/2089) 같은 호스트에서의 라이브 스토리지 이동 타당성 검증 | [#2086](https://github.com/ablecloud-team/ablestack-cloud/issues/2086) | [라이트](previews/same-host.png) · [다크](previews/same-host-dark.png) |

P0의 오퍼링·로컬 실행을 완료한 뒤 볼륨 배치가 필요한 복제·마이그레이션에 적용한다. P1은 정지 VM의 독립 Full 복제와 다른 호스트에서의 라이브 스토리지 이동을 먼저 검증한다. P2는 실행 중 원본 복제와 RBD의 RAW `off` 조합으로 확대하며, 같은 호스트 이동의 실행 여부는 다중 디스크 부분 전환 복구를 검증한 뒤 결정한다.

## 1. Europa 호스트 로컬 디스크 오퍼링 추가·복제

**화면** 서비스 오퍼링 > 디스크 오퍼링

**현행** `Europa 방식 (기본)` 전환 시 공유로 설정되며 Local 선택과 제출이 막힌다.

**개선** 추가·복제에서 Europa와 호스트 로컬을 함께 선택한다. 목록·상세에 스토리지 유형과 요청 정책을 표시한다.

- 기존 `storagetype`, `allocationformat`, `allocationpolicy` 및 v1 details 계약을 사용한다. 새 오퍼링의 형식·정책과 암호화 충돌을 등록·복제에서 같은 규칙으로 검증한다.
- 공유↔Local 전환과 원본 복제에서 명시적 정책을 보존한다. 사용할 수 없는 조합은 입력과 이유를 표시하고 사용자가 수정할 때까지 제출을 막는다.
- 오퍼링의 정의와 실제 배포 여부를 구분한다. 등록 결과는 Local과 요청값으로 표시하고 실행 조건은 대상 풀/호스트 선택 시 확인한다. 제품 UI 활성화는 로컬 실행 및 배치 지원과 함께 적용한다.

[현행·개선 비교](previews/offering.png) · [다크 비교](previews/offering-dark.png)

## 2. 호스트 로컬 볼륨 실행·배치와 Mold 선택 화면

**화면** 가상머신 > 볼륨 > 생성 및 연결 · 가상머신 생성

**현행** 명시적 정책의 풀 후보와 Agent capability는 GFS2·RBD를 전제로 하며 호스트 로컬 옵션이 없다.

**개선** 할당 가능 로컬 풀의 소유 호스트와 요청 정책을 확인한다. 부적합 후보에는 이유를 표시하고 완료 시 실제 적용 정책을 조회한다.

- 호스트 범위 `Filesystem` 풀의 소유 연결·KVM·존 로컬 활성화·권한·태그·용량을 관리/최종 배치에서 일관되게 검증한다.
- Local용 Agent capability와 create/copy 실행 경로를 연결한다. 기본 검증 조합은 RAW `off` 및 QCOW2 `metadata`이며 `falloc`과 `full`은 실제 파일시스템·QEMU 동작을 검증한 조합부터 노출한다.
- 데이터 볼륨 생성·연결과 연결 디스크 오퍼링을 사용한 ROOT 배포에 같은 제약을 적용한다. 작업 소유 이미지·볼륨·풀·크기·형식·정책 증거가 일치한 뒤 Ready를 확정한다.

[현행·개선 비교](previews/placement.png) · [다크 비교](previews/placement-dark.png)

## 3. 정지 VM의 로컬·GFS2 교차 풀 Full 복제

**화면** 가상머신 > 작업 > 복제

**현행** 복제 대화상자와 API에 ROOT/DATA별 대상 풀 선택이 없다. 명시적 정책 경로는 원본 풀을 사용한다.

**개선** 대상 호스트와 각 디스크의 대상 풀/오퍼링, 형식·정책 및 Full 복제 가능 여부를 확인한다.

- 정지 VM을 시작점으로 같은 KVM 존의 Local A↔B, Local↔GFS2, GFS2 Pool A↔B를 각 방향별로 지원 검증한다. 대상 생략 시 기존 경로를 사용한다.
- 대상 호스트·ROOT/DATA별 풀·필요시 동등 정책의 대상 오퍼링을 받는다. 사용자 권한·소유 호스트·태그·용량·백엔드·형식/정책을 사전/큐 실행 시 확인하고 배치 요청 지문에 정규화된 매핑을 포함한다.
- 교차 풀 대상은 독립 Full로 생성한다. 각 디스크의 원본 안정 상태와 대상 데이터·형식·크기·할당 증거가 일치한 뒤에만 기동 가능 상태를 표시한다.

[현행·개선 비교](previews/clone.png) · [다크 비교](previews/clone-dark.png)

## 4. 라이브 마이그레이션의 호스트·볼륨별 사전 검증

**화면** 가상머신 > 작업 > 마이그레이션

**현행** 단일/볼륨별 풀 입력은 있으나 UI에 형식과 정책까지 반영된 후보가 없다. 자동 할당 판정과 API 제출이 서로 다른 호스트 키를 읽는다.

**개선** 대상 호스트에 대해 각 볼륨의 이동/공유 풀 유지, 사용 가능 대상, 차단 사유, 최종 매핑을 표시한다.

- 실행 중 VM의 대상 호스트에 대해 모든 ROOT/DATA의 이동 또는 공유 풀 유지 계획을 반환한다. 기존 `migrateto` 계약을 사용하며 관련 없는 VM/볼륨 매핑을 거절한다.
- 대상 호스트 후보 조회와 볼륨별 풀 선택을 권한·풀 소유/연결·가용량·태그·Agent·형식/정책·CPU/네트워크·보호 작업 검사와 연결한다. 자동 선택과 제출 분기에 API `requiresStorageMotion`을 일관되게 사용한다.
- 호스트/풀 변경 시 이전 후보·검증 결과를 폐기한다. 작업 큐에서 같은 매핑으로 다시 검증하며 실행 활성화는 라이브 전송 작업과 함께 적용한다.

[현행·개선 비교](previews/preflight.png) · [다크 비교](previews/preflight-dark.png)

## 5. 호스트 간 라이브 스토리지 전송·전환·복구

**화면** 가상머신 > 작업 > 마이그레이션 진행

**현행** 명시적 정책 경로는 서버에서 차단되고 일반 UI는 비동기 작업의 성공/오류를 표시한다. 일부 작업 응답 유실에서 대상 VM 전원 상태가 성공 판정에 쓰인다.

**개선** 대상 준비·디스크 전송·전환·검증과 복구 상태를 보여 주며 완료 확인 전 원본 정리를 보류한다.

- Local A↔B를 먼저, 이어서 Local↔GFS2와 GFS2 풀 간을 검증한다. 검증한 동일 형식/정책에서 대상 이미지를 미리 만들고 비공유 디스크 전체 전송과 VM 전환을 연결한다.
- 호스트, 도메인과 실제 디스크 경로·형식·크기·정책 증거 및 원본 쓰기 종료를 대조한 후 공개 VM/볼륨 UUID·장치 순서를 유지한 상태로 DB 위치를 확정한다.
- 타임아웃·Agent/관리 서버 재시작 시 두 호스트와 작업 소유 리소스를 재조회한다. 확정 전에는 재시도·원본 정리·양쪽 기동을 상태별로 통제하고 사용자에게 현재 운영 호스트를 표시한다.

[현행·개선 비교](previews/live.png) · [다크 비교](previews/live-dark.png)

## 6. 실행 중 VM의 스토리지 간 Full 복제

**화면** 가상머신 > 작업 > 복제 · 작업 결과

**현행** 기존 GFS2 fast clone과 RBD 스냅샷 경로가 있으며, GFS2의 명시적 RAW는 검증된 복제를 위해 정지 상태를 요구한다.

**개선** 지원하는 소스 조합에서 디스크 일관 시점·복사 진행을 표시한다. 일관 시점을 확보할 수 없는 조합에는 정지 후 복제를 안내한다.

- 정지 VM에서 검증한 교차 풀 Full 복제 위에 소스 실행 중 일관 시점 확보와 해제 절차를 추가한다.
- 검증한 스냅샷/오버레이 입력을 모든 ROOT/DATA에 같은 작업 시점으로 연결한다. Running RAW 등 확보 경로가 없는 조합을 사전 거절하고 기존 보호·백업·스냅샷 가드를 적용한다.
- 작업 진행 및 실패 정리를 배치 상태에 연결한다. 원본 쓰기 경로 복구와 임시 스냅샷/체인 소유권을 확인한다.

[현행·개선 비교](previews/running-clone.png) · [다크 비교](previews/running-clone-dark.png)

## 7. RBD 교차 풀 복제·라이브 이동의 지원 조합 확대

**화면** 가상머신 복제·마이그레이션 > 대상 스토리지

**현행** 명시적 RBD 복제는 동일 풀 UUID가 필요하고, 기존 비관리 파일 이동 경로는 RBD용 형식/정책 결과 검증을 제공하지 않는다.

**개선** RBD↔파일 풀과 RBD 풀 간 후보를 작업별 검증된 조합에 한해 표시한다. QCOW2→RBD는 현재 지원되지 않는 형식으로 명시한다.

- Local↔RBD, GFS2↔RBD, 서로 다른 RBD 풀을 방향·작업 단위로 검증한다. 공통 RAW `off`의 독립 Full 복제와 라이브 이동을 각기 독립적으로 개방한다.
- RBD 이미지의 pool/namespace/인증과 실제 KVM 디스크 정의를 확인한다. RAW `full`은 양쪽에서 물리 할당과 결과 증거가 확인될 때 별도로 활성화한다.
- QCOW2↔RAW 또는 정책 전환은 사용자에게 기존 형식과 차단 사유를 보여 주고 이 단계의 자동 변환을 막는다.

[현행·개선 비교](previews/rbd.png) · [다크 비교](previews/rbd-dark.png)

## 8. 같은 호스트에서의 라이브 스토리지 이동 타당성 검증

**화면** 가상머신 > 작업 > 마이그레이션

**현행** 스토리지 동반 VM 라이브 이동 API는 원본과 대상이 동일한 호스트인 요청을 거절한다.

**개선** 동일 호스트 옵션의 지원 여부를 확인할 수 있다. 검증된 조합에는 이동 디스크와 단계가 표시되고 부분 전환 확인 중에는 재시도·정리가 제한된다.

- 호스트 이동과 구분되는 같은 호스트 스토리지 이동 모드의 지원 조건을 설계한다. 소스/대상 풀 접근성과 준비·동기화·다중 디스크 전환을 실험한다.
- 일부 디스크만 전환된 상태와 Agent 응답 유실에서 XML·DB·실제 쓰기 경로를 다시 대조하고 복구할 수 있는지 확인한다. PowerFlex 개별 볼륨 코드는 참고에 사용한다.
- 부분 전환 상태를 안전하게 해결할 수 있는 조합에만 실제 실행을 공개한다. 기준에 미달하면 화면은 차단 사유와 기존 호스트 간 경로 안내를 표시한다.

[현행·개선 비교](previews/same-host.png) · [다크 비교](previews/same-host-dark.png)

## 목업 검증

Windows Chrome에서 오퍼링 유형 전환, 로컬 풀 배치 차단, 복제 부분 실패, 사전 검사 재실행, 라이브 이동 응답 유실과 같은 호스트 부분 전환을 검증했다. 라이트·다크 비교 16장과 1024·390·320px 예시 상태를 확인했다.

## 통합 완료 기준

- 로컬 RAW `off`와 QCOW2 `metadata`는 실제 KVM 배포 증거로 확인한다. `falloc`·`full` 및 RBD 조합은 작업/방향별 검증을 통과한 조합을 표시한다.
- ROOT·DATA의 장치 순서, 데이터, 요청/적용 정책을 대조한다. 복제는 새 UUID와 독립 이미지, 라이브 이동은 공개 UUID 유지와 단일 실행 호스트, 검증 이후 원본 정리를 확인한다.
- 기존 호스트 전용 이동, Local·GFS2·RBD, 동일 풀 Full/Linked 및 정지 VM 스토리지 이동을 회귀 검증한다. 기존 [로컬 오퍼링 설계](../issue-2080-europa-local-disk-offering.ko.md)와 [교차 풀 작업 설계](../issue-2080-vm-cross-storage.ko.md)를 따른다.
