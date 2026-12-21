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

# FT 주기 점검과 보조 호스트 유지보수 진입 제어 (#2325)

정상 점검을 기다리는 동안에는 운영자 요청을 같은 비동기 작업 안에 유지한다. 대기 대상은 같은 보호 ID의 주기 관측 한 건이다. 다른 상태 변경은 기다리거나 반복하지 않는다.

- 정기 관측만 별도 토큰으로 표시한다. 전원 이벤트와 자동 승격은 운영자가 선점할 수 없다. 관측 결과가 현재 세대의 정상 응답일 때만 대기자를 깨워 변경을 허용한다. 시간 초과, 중단, 장애, 미확정 상태는 안전하게 거부한다.
- 같은 보호 쌍의 대기자는 한 명으로 제한한다. 대기 중 뒤따른 주기 점검의 재선점을 막는다. 다른 보호 ID는 독립적으로 처리한다.
- 직접 준비·재개와 계획 작업을 같은 진입 경로에 연결한다. 관측 대기는 전환 명령 전 한 번만 허용한다. 기존의 예외 메시지 기반 전체 작업 재실행을 제거한다.
- 진입 후 원본과 피어, 호스트, 보호 세대, 활성 측, 전송·펜스 및 유지보수 표식을 다시 확인한다. 기존 전역 펜스 잠금으로 관리 서버 간 실행과 승격을 직렬화한다. 응답 유실 시 자동 재전송하지 않는다.
- 서비스 계층에서 정상 경합, 실제 장애, 중복 요청과 오래된 상태를 검증한다. Mold에서는 실제 점검과 겹치는 유지보수 준비, 재개, 원본 장애와 피어 승격, 페일백 및 서비스 응답을 확인한다.
