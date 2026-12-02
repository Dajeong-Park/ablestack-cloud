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

# Nutanix AHV DR 초기 동기화

Cloud #957은 `NUTANIX_DIRECT` 원본 사이트와 `MOLD_KVM` 대상 사이트를 연결한다. 사이트 주소에는 Prism Element, 자격증명 주소에는 Prism Central을 저장한다. 기존 `DrSiteCredential`을 참조하고 TLS 검증 기본값은 켜둔다. PC와 PE가 같은 관리 대상 클러스터를 보고하는지 각각의 클러스터 UUID로 확인한다.

원본 VM, 디스크와 NIC는 PE에서 조회한다. 논리 장치 ID와 물리 vDisk ID의 필드를 구분한다. 디스크 검사는 CD-ROM을 제외하고 대상과 개별 물리 vDisk UUID·용량을 대응시킨다. 선택한 네트워크, 컴퓨트·디스크 오퍼링, 저장소는 공통 대상 매핑을 사용한다.

`NUTANIX_TO_KVM`은 `FTCTL_DR`로 실행하며 대상 사이트에서 현재 작업자를 선택한다. Plan은 원본 AHV 호스트에 고정하지 않는다. runtime profile의 원본 주소·VM ID와 Agent의 인증 채널을 분리하고 `dr-nutanix-snapshot-nfs-full-seed-v1` 역량을 가진 호스트에서 실행한다. 한 번의 Full Seed 또는 Full Reseed를 실행하고 기존 다중 디스크 checkpoint 합의 후 복구 지점을 게시한다.

Mold는 최초 복제를 제공하고 테스트/운영 페일오버, 페일백, 재보호를 차단한다. 증분과 복구는 후속 이슈 검증에 맞춰 추가한다.

## 작업자 전환

새 동기화는 현재 사용 가능한 호스트에서 시작한다. 진행 중인 실행은 Agent 수락 단계에 기록된 호스트에서 상태를 읽고 같은 호스트에 취소를 보낸다. 수락 호스트가 잠시 내려가면 다른 호스트의 로컬 상태를 실행 실패 증거로 사용하지 않는다. 이전 호스트가 복귀하더라도 활성 실행과 체크포인트 확인은 수락 호스트에서 이어진다.

Cloud는 내구성이 확인된 최신 복구 지점과 관측한 최신 복제 시도 중 더 높은 순번을 작업 프로필에 전달한다. `dr-nutanix-checkpoint-floor-v1`을 요구하여 순번을 해석하는 패키지에서만 새 실행을 허용한다.
