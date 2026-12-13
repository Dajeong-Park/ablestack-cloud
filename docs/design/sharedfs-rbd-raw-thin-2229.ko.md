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

# SharedFS ROOT에 RBD RAW/thin 허용

관련 이슈 [#2229](https://github.com/ablecloud-team/ablestack-cloud/issues/2229)

## 코드에서 확인한 원인

- SharedFS 컴퓨트 오퍼링 검사는 연결된 ROOT 디스크 오퍼링의 할당 계약을 읽는다. Europa에서 명시적 `RAW/thin`은 `allocation.requested.format=raw`, `allocation.requested.policy=off`로 저장된다. 현재 `creationOfferingEligibility`는 명시적 `off`를 `ROOT_POLICY_THIN`으로 분류해 풀이나 에이전트 기능을 확인하기 전에 거부한다. 명시적 계약이 없는 레거시 `THIN`도 별도 조건으로 거부된다. [SharedFS 오퍼링 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/plugins/storage/sharedfs/storagevm/src/main/java/org/apache/cloudstack/storage/sharedfs/lifecycle/StorageVmSharedFSLifeCycle.java#L234-L257)
- `listSharedFSServiceOfferings`의 선택 가능 여부와 `createSharedFS`의 서버 사전 검증은 이 검사 결과를 함께 사용한다. 기본 SystemVM 템플릿과 전용 컴퓨트 템플릿을 사용하는 경로에 모두 적용된다. [목록 응답](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/server/src/main/java/org/apache/cloudstack/storage/sharedfs/SharedFSServiceImpl.java#L319-L325) · [생성 사전 검증](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/plugins/storage/sharedfs/storagevm/src/main/java/org/apache/cloudstack/storage/sharedfs/lifecycle/StorageVmSharedFSLifeCycle.java#L260-L320)
- 할당 계약과 KVM 에이전트는 RBD의 `RAW/off` 생성·복사에 `rbd-thin`을 지원한다. 기존 Zone 단위 `validateCreate`는 RBD, GFS2, Local 중 적합한 풀이 있으면 성공하므로 ROOT에 RBD를 요구하는 조건을 별도로 전달해야 한다. [할당 계약](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/api/src/main/java/com/cloud/storage/VolumeAllocationPolicy.java#L160-L181) · [에이전트 지원 확인](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/storage/RbdVolumeAllocation.java#L325-L353) · [관리 서버 풀 검사](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/server/src/main/java/com/cloud/storage/VolumeAllocationManagerImpl.java#L185-L258)

## 개선 설계

1. **ROOT 오퍼링 자격 검사**
   명시적 `raw/off` 계약을 가진 오퍼링은 RBD에 배치할 수 있을 때 선택을 허용한다. 기존 할당 계약 검증을 재사용해 Zone, 풀 상태, ROOT 스토리지 태그와 공유/로컬 범위, KVM 호스트 접근성, 에이전트의 `create/copy` 지원을 확인한다. Zone의 일반 풀 검사를 통과하는 것만으로 선택을 허용하면 GFS2만 있는 Zone에서도 통과하므로 RBD 후보를 대상으로 검증한다. 목록과 생성 API는 같은 자격 판정을 사용하고, 생성 시에는 네트워크와 DATA 볼륨이 부과하는 배치 제약까지 적용한다.
2. **ROOT 배치와 재검증**
   SharedFS VM의 최초 배치에 ROOT 볼륨 전용 RBD 풀 제약을 전달한다. 기존 배치 플래너가 계산한 호스트·풀 후보와 교차시켜 접근 가능한 후보를 선택한다. 생성 워크플로의 최초 기동과 재시도에서 제약을 다시 적용하고, ROOT 스토리지 작업 직전 선택된 풀을 지정해 할당 계약을 확인한다. 적합한 RBD 후보가 없어지면 다른 백엔드에서 ROOT를 만들기 전에 중단한다. 초기 할당이 시작된 경우 기존 SharedFS 생성 실패 및 재시도 경로에서 서비스 VM과 생성 소유 볼륨을 처리한다. [서비스 VM 할당과 기동](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/server/src/main/java/org/apache/cloudstack/storage/sharedfs/SharedFSServiceImpl.java#L906-L929)
3. **선택 불가 사유**
   명시적 `raw/off`에 적합한 RBD를 확인할 수 없으면 기존 `ROOT_POLICY_UNAVAILABLE` 코드와 `serviceofferingid` 필드를 사용한다. 오퍼링 목록과 생성 실패 화면에 사용 가능한 RBD ROOT 풀이 필요하다는 안내를 표시한다. 레거시 `THIN`에 적용하는 `ROOT_POLICY_THIN` 문구에서는 `OFF` 표기를 제거한다.
4. **적용 범위**
   SharedFS 서비스 VM의 명시적 `raw/off` ROOT 생성에 적용한다. `storageid`는 신규 DATA 볼륨용 공개 입력으로 계속 사용한다. 기존 DATA 볼륨 재사용, 레거시 ROOT `THIN`·`SPARSE`·`FAT` 처리와 비정상 계약, 권한, 템플릿, 아키텍처, 동적 확장, ROOT 크기 검증은 기존 기준을 따른다. [DATA 풀 사용](https://github.com/ablecloud-team/ablestack-cloud/blob/20179fc8807bbec777887ea82098c0404cd95c6c/server/src/main/java/org/apache/cloudstack/storage/sharedfs/SharedFSServiceImpl.java#L934-L953)

## 인수 조건

| 시나리오 | 기대 결과 |
| --- | --- |
| 적합한 RBD만 있는 Zone | 기본 SystemVM 및 전용 컴퓨트 템플릿 경로에서 오퍼링 선택과 SharedFS 생성이 가능하다. 실제 ROOT 풀의 유형과 볼륨 할당 증적에서 `RBD`, `RAW/off`, `rbd-thin`을 확인한다. |
| RBD와 GFS2가 섞인 Zone | GFS2도 배치 후보가 되는 환경에서 ROOT는 조건에 맞는 RBD를 사용한다. 별도로 선택한 DATA 풀 또는 기존 DATA 볼륨도 정상적으로 연결된다. |
| GFS2 전용 Zone, RBD 다운, 태그 불일치, 접근 가능 호스트 또는 에이전트 기능 부재 | 목록에 선택 불가 사유가 표시되고, 직접 생성 API를 호출해도 같은 제약이 적용된다. |
| 목록을 조회한 뒤 RBD가 사용할 수 없는 상태로 변경 | 배치에서 다른 적합한 RBD를 찾거나 생성이 실패한다. 비RBD ROOT 이미지나 고립된 서비스 VM·신규 볼륨이 남지 않는다. |
| 레거시 `THIN`, `SPARSE`·`FAT`, 다른 명시적 정책 | 기존 자격 판정과 생성 동작을 유지한다. |

서버 자격 판정 테스트와 배치 테스트로 목록·생성의 일관성, 혼합 Zone의 폴백 차단, 재시도를 검증한다. 실제 RBD 시험에서는 Mold UI와 생성 API의 결과를 확인하고 ROOT 풀 유형과 할당 증적을 대조한다.
