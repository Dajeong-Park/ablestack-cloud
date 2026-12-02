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

# Nutanix AHV DR 반복 복제

Cloud는 전체 복제와 동일한 Nutanix 사이트·계획·디스크 매핑 계약을 사용한다. 증분 가능한 Agent의 기능을 확인한 뒤 계획에 설정된 복제 주기로 FTCTL 스케줄러를 실행한다. 최초·누락 기준점·명시적 재시드는 전체 복제로 표시한다. 증분과 무변경은 공급자에서 검증한 증거와 대상 체크포인트 확인을 거친 뒤에만 표시한다.

Nutanix의 읽기 전용 NFS와 대상의 직접 I/O 전송에는 NBD 장치가 없다. 완료 계약은 계획/실행/디스크 세트의 일치, FTCTL의 실제 변경 영역 복사·검증, 대상 체크포인트 합의를 확인한다. 기존 VMware·ABLESTACK 증분의 NBD 검증 요건은 각각의 전송에 적용한다.
