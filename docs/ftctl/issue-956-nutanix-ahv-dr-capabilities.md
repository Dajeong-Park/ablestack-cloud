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

# Nutanix AHV 원본 DR 데이터 경로 검증

Cloud #956과 [Qemu #105](https://github.com/ablecloud-team/ablestack-qemu-exec-tools/issues/105)의 PoC는 Prism Central pc.7.3.1.18, Prism Element AOS 7.0.1.15, AHV 10.0.1.9에서 수행했다. Rocky Linux, Ubuntu, Windows Server 2022의 원본 9대에서 UEFI와 데이터 디스크 2개를 확인했다. IDE, SATA, SCSI 구성이 포함됐다.

## API와 기능 범위

| 항목 | 검증 결과 | 구현 조건 |
| --- | --- | --- |
| VM과 디스크 조회 | PC v4.0·v4.1 및 v3, PE v2·v3 VM 조회 응답 확인 | AHV 클러스터 UUID와 VM UUID를 함께 저장한다. PC 디스크 ID와 PE 물리 vDisk UUID를 버스·인덱스로 연결한다. PE에서 CD-ROM이나 서비스 디스크를 제외한다. |
| Full Seed | PE v3 스냅샷의 완료 상태 및 파일 매핑을 확인하고 NFS에서 전체 디스크를 읽었다. GFS2/qcow2와 Ceph RBD에서 두 디스크 모두 전체 비교를 통과했다. | PE API HTTPS 및 스토리지 컨테이너의 읽기 전용 NFS 접근을 검증한 작업자에만 배치한다. |
| 증분 | PE v3 변경 구간과 이후 스냅샷을 사용했다. Windows 시스템 디스크의 실제 변경 15구간(102,400바이트)을 두 대상에 적용했다. 같은 VM의 두 번째 디스크는 쓰기 없이 두 디스크의 전체 바이트 비교를 통과했다. | 유효한 이전 스냅샷과 현재 스냅샷, 동일한 디스크 ID·크기·버스·인덱스, 모든 구간 페이지 조회 완료, 두 스냅샷의 원본 일치가 필요하다. |
| NO_CHANGE | Rocky 원본의 두 디스크에서 변경 구간 0개를 받고 두 저장소의 기존 복제본을 이후 스냅샷과 전체 비교했다. | 디스크마다 명시적인 정상 종료 응답이 필요하다. HTTP 실패, 누락된 응답, 잘못된 커서, 누락된 디스크는 실패로 처리한다. |
| Baseline 손실 | 존재한 적 없는 경로는 두 디스크에서 HTTP 400이었다. API로 삭제를 확인한 직후의 실제 기준 경로는 변경 구간 0개를 반환했다. | 변경 구간 조회 전에 기준 스냅샷의 소유권과 존속 여부를 확인하고 마지막 복구 지점을 보존한다. 새 Full Seed 작업이 전체 디스크를 확인한 후 기준을 바꾼다. API나 인증 오류는 먼저 원인을 해결한다. |
| PC v4 데이터 보호 | v4.1 복구 지점의 생성, 메타데이터 조회, 삭제를 확인했다. 검증 환경의 v4.2·v4.3 VMM/DP 조회는 404였다. | v4에서 전체 디스크를 읽고 임시 복원 자원의 수명을 검증한 뒤 v4 데이터 전송을 활성화한다. |
| 복구와 권한 전환 | GFS2와 RBD의 복제 바이트 확인까지 수행했다. | 테스트/운영 복구, 원본 단절, 보호 해제는 #959에서 검증한 동작을 공개한다. 계획 페일오버에는 원본 fencing 확인이 필요하다. |
| 역방향 | Mold에서 AHV로 작성하거나 권한을 원복하는 데이터 경로는 검증 범위에 없었다. | 페일백, 재보호, 역방향 복제는 API와 UI에서 차단한다. |

Prism Central에서 검색 및 연결 정보를 검증하고, 스냅샷과 변경 구간에는 실제 Nutanix 클러스터의 Prism Element를 지정한다. PoC는 PE의 v3 경로를 직접 관찰했다. 도입 환경마다 경로와 라이선스 지원을 사전에 확인하고, 인증서 신뢰를 검증한다. PC 라이선스 조회는 응답했으나 최소 상용 등급 및 독립 서비스 계정 역할은 이 조회로 확정할 수 없었다. 관리자 주체의 API 접근과 무인증 HTTP 401을 관찰했다. 비인가 컨테이너의 NFS 마운트는 서버가 거부했다. 작업자는 Prism Element TCP 9440과 지정 컨테이너의 TCP 2049에 접근해야 한다. 별도 파일 공유의 범위를 자동으로 넓히지 않는다. [Nutanix API 가이드](https://www.nutanix.dev/nutanix-api-user-guide/) · [Prism v2 API](https://www.nutanix.dev/api_reference/apis/prism_v2.html) · [Prism v3 API](https://www.nutanix.dev/api_reference/apis/prism_v3.html)

## Cloud와 FTCTL 간 계약

- 방향은 Nutanix AHV → ABLESTACK으로 등록한다. 저장소별 복구 가능 범위는 동일한 공급자 계약에서 확인한다. VMware와 ABLESTACK 기존 방향은 기존 계약을 계속 사용한다.
- Plan에는 PC/PE와 원본 클러스터·VM UUID, credential reference, 디스크 및 NIC 인벤토리, 대상 컴퓨트·스토리지·네트워크 매핑을 둔다. Cloud의 N2K 인벤토리 어댑터가 기존 전송 모델로 정규화하는 VM 사양과 디스크·NIC 필드를 재사용한다. 소스 마이그레이션 작업의 종료·정리 흐름은 DR에서 호출하지 않는다.
- 대상 VM에는 운영자가 선택한 컴퓨트 및 디스크 오퍼링을 적용한다. 펌웨어·부팅 순서·컨트롤러·디스크 식별·NIC 배치를 실제 원본 기준으로 보존하거나 적용할 매핑을 명시한다.
- Agent가 인증 참조를 실행 시점에 확인한다. API 응답, profile, 이벤트 및 명령 인수에는 인증 정보의 평문을 기록하지 않는다. 인증서나 신뢰 저장소 변경은 승인된 자격증명 갱신 경로를 사용한다.
- FTCTL에 스냅샷 식별자, 스냅샷 시각, 원본 VM·디스크의 식별 정보, 선택한 대상 경로를 전달한다. 디스크를 전부 확인한 이후 durable checkpoint를 게시하고 기존 유효 지점과 별도로 기록한다. 부분 복사, 취소, lease 유실에는 복구 가능 상태를 게시하지 않는다.
- 스냅샷·대상 이미지·마운트의 소유권은 Plan·Run·lease 및 provider ID로 확인한다. 원본 VM과 타 계획의 자원은 보존한다. 정리가 지연되면 소유권과 오류를 기록해 확인한 자원만 다시 정리한다.

## 재현과 후속 범위

1. PC와 PE의 실제 버전과 AHV 클러스터 UUID를 확인한 후, PE v2 VM 인벤토리의 `vm_disk_info`와 PC VM 목록의 버스·인덱스를 대조한다.
2. 정확한 VM UUID의 crash-consistent 스냅샷을 생성한다. `COMPLETE` 응답의 원본 VM 및 소유 이름을 검증하고 실제 데이터 디스크별 스냅샷 파일을 추린다.
3. GFS2 및 RBD 작업자가 NFS를 읽기 전용으로 마운트한다. 각 물리 vDisk UUID 경로와 논리 크기를 검증하고, raw에서 qcow2 또는 raw RBD로 복사한 뒤 전체 논리 바이트를 비교한다.
4. 같은 VM의 두 번째 스냅샷에서 기준·현재 파일의 변경 구간을 비교한다. 양쪽 테스트 복제본에 실제 구간을 적용한 후 두 디스크를 현재 스냅샷과 각각 비교한다. 모든 구간이 0개인 경우에는 기존 복제본과 현재 스냅샷을 비교한다. 잘못된 기준 경로에서 쓰기 이전에 실패하는지 확인한다.
5. 소유권을 점검해 PoC의 스냅샷, 복구 지점, 테스트 이미지, 마운트를 해제하고 정확한 ID의 삭제를 확인한다. 구성과 원본 9대의 VM·디스크 식별자 및 전원 상태를 전후 비교한다.

일회용 VM에서 정지 상태와 AHV 호스트 변경 후 두 디스크를 각각 식별하고 이전 기준 대비 NO_CHANGE를 확인했다. 실험용 스냅샷 7개, v4 복구 지점 1개, 일회용 VM 1대, 임시 대상 디스크 8개를 회수했다. 원본 9대의 UUID·전원·펌웨어 및 디스크 구성은 전후 일치했다.

이 경로에서 #957 Full Seed 및 #958 증분 구현을 진행할 근거를 확보했다. 복구 구현은 공통 KVM 대상 체크포인트를 사용해 #959에서 확인한다. v4 전환에는 복구 지점 메타데이터와 함께 실제 바이트 읽기 검증을 적용한다. [Nutanix v4 변경 구간 안내](https://www.nutanix.dev/2025/01/15/nutanix-v4-disaster-recovery-api-series-part-2-changed-blocks-tracking-cbt-and-changed-regions-tracking-crt/) · [Nutanix 개발자 포털](https://developers.nutanix.com/)

스토리지별 검증 결과와 재현 명령은 [Qemu Epic PR #116](https://github.com/ablecloud-team/ablestack-qemu-exec-tools/pull/116)의 PoC 문서에 함께 기록했다.
