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

# FT 재보호 확인과 게스트 관측

작업 대기와 신규 요청을 구분한다. 원본·피어·이전 세대와 새 세대를 묶어 재보호를 관측하고, 대기 중에는 역동기화를 다시 실행하지 않는다. 완료 판정에는 원본 복귀와 펜싱 해제, COLO 역할과 게스트 준비 확인이 필요하다.

등록 전 두 KVM 호스트의 실제 머신 유형과 CPU를 비교한다. 호환성을 알 수 없으면 등록을 중지한다. 공통 모델의 적용은 관리자가 정지된 개별 VM에 명시적으로 요청한 경우에 한한다.

체크포인트 중 명령 실행 거부는 관측 불가로 취급한다. 게스트 응답 제한 초과는 별도 표본으로 확인하고, 관측 시각과 세대를 검사한다. 복구 직전에는 유효한 장애를 다시 확인한다. 원본 QEMU 종료 및 패닉 경로는 게스트 응답 재시도를 기다리지 않는다.
