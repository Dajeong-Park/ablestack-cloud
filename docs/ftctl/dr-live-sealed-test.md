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

# 봉인된 RBD 체크포인트 기반 격리 테스트

Mold와 FTCTL이 dr-live-sealed-test-v1을 함께 지원할 때만 격리망 또는 NIC 비활성화 테스트에 적용한다. 준비 시 Cloud가 READY 체크포인트와 모든 RBD 디스크를 확인하고 liveSealedTest 및 checkpointExistingSealRequired를 부여한다. 작업 ID별 프로필과 상태를 사용하고 복제 제어와 대상 내보내기는 변경하지 않는다. 호스트는 기존 체크포인트 참조와 봉인 메타데이터를 대조하고 임대된 스냅샷에서만 클론을 생성한다. 봉인본 누락 또는 참조 불일치는 실패로 종료한다.

Cloud는 기존 복구 의도 테이블에 UNCHANGED를 저장한다. 정리는 원래 테스트 실행에 저장된 의도를 사용하며 기존 스케줄러를 재개하거나 대상 내보내기를 교체하지 않는다. 이전 호스트와 파일 스토리지는 기존 장벽을 유지한다. 운영 전환과 원복에는 적용하지 않는다.
