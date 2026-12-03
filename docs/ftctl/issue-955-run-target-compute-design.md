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

# 실행별 DR 대상 컴퓨트 계약 (#955 / #109)

- 지원되는 Mold 대상의 운영·테스트 페일오버에서만 대상 오퍼링과 CPU 수, CPU 속도(MHz), 메모리(MiB)를 받는다. 고정형 오퍼링 필드는 오퍼링을 따르고, 가변 필드는 실행값과 Plan 기본값 순으로 결정한다. 값이 부족한 과거 동적 Plan은 대상 오퍼링과 값을 보완해야 하며 원본 조회 없이 검증한다.
- API가 받은 필드의 정규화된 값과 실제 적용할 값을 기존 Run 요청 JSON에 별개로 저장한다. 확정된 오퍼링 UUID 및 사양은 실행 재시도와 재시작의 기준이다. 같은 idempotency key로 입력을 변경하면 기존 Run과 자원을 유지하고 충돌을 반환한다.
- Cloud가 Plan 소유자와 호출자의 오퍼링 접근 권한, 범위, 변경 조건과 용량을 확인한다. 대상의 스냅샷 재검증에서 유효성 또는 사양이 달라지면 중단한다. 운영 replica의 변경은 보호 Plan과 Run 소유권이 확인된 정지 VM에서 기존 VM 오퍼링 변경 절차로만 수행한다. 실행 사양을 확인한 뒤 기동하며, 실패한 경우 기동하지 않고 재시도 또는 기존 복구 절차를 사용한다. 대상 VM이나 디스크를 삭제해 재생성하지 않는다.
- Cloud가 FTCTL에 전달하는 기존 profile의 `request.targetCompute`에는 `serviceOfferingId`(UUID), `cpuNumber`, `cpuSpeed`, `memoryMiB`를 넣는다. FTCTL은 해당 Plan/Run의 동일 스냅샷을 게스트 준비 manifest의 `target.compute`에 기록한다. 소스 사양 및 boot hardware와 별개다. 실행 전용 정보는 Plan 매핑과 역방향 재복제의 기본 사양에 반영하지 않는다.
- 기존 테스트 세션은 동일 Run이 소유한 VM만 다시 사용한다. 신규 테스트 VM과 해당 세션 자원만 변경·정리한다. 정리 후 Plan과 운영 replica 설정을 비교한다.
- 검증은 두 실행 유형에서 신규·기존 및 고정형·가변형, 작고 큰 사양, 충돌·실패·재시작과 원본 단절을 포함한다. 실제 VM XML의 CPU·메모리, Cloud Run, FTCTL manifest를 대조한다. 기존 DR lifecycle 및 release tombstone도 확인한다.

### 운영 페일오버의 신규 대상 VM

- 기존 보호 복제 VM이 사라졌을 때 대상 저장소에 내구성 있는 복원점과 같은 Plan·replica의 분리된 볼륨 세트가 남아 있으면 운영 페일오버에서 VM을 생성할 수 있다. 정상 보호 준비와 테스트 페일오버 조건은 기존대로 유지한다.
- 등록 전에 원본 권위와 대상의 디스크별 claim·UUID·경로·형식 및 root 볼륨을 확인한다. 다른 VM에 연결된 볼륨, 누락된 볼륨과 이미 존재하는 다른 VM은 재등록하지 않는다. 기존 VM claim은 삭제가 확인된 VM에 한해 교체한다.
- 같은 Run에서 등록한 VM을 재사용한다. 변경된 VM identity를 새 소유권 세대로 FTCTL에 확인받고 Run의 확정 사양과 디스크를 갖춘 정지 VM을 일반 cutover에 넘긴다. Plan에는 기본 사양을 유지한다.

### 페일백 보호 재개

- 페일백의 정방향 NBD export 전환에서 같은 Run, worker와 디스크 매핑을 재확인할 때 같은 export 세대를 재사용한다. 보호 재개 상태 조회가 늦어도 진행 중인 전송의 export를 다시 중지하지 않는다.
- 원본 기동 후 커밋 응답을 검증하는 단계는 일반 역방향 복제 실패의 정리 경로로 진입하지 않는다. 커밋이 확인된 뒤 정방향 복제에 실패하면 원본 권위를 유지하고 보호 재개를 재시도한다.
