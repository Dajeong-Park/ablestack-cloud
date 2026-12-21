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

## 목적

이슈 #2313과 #2319에 따라 FT 재보호의 실제 종료 결과를 확인합니다. 보호 세대, 대상 호스트, 보조 VM 실행과 펜싱 확인 조건을 유지합니다.

## 검증 기준

- Glue ↔ GFS2 양방향에서 기존 보호 쌍과 볼륨을 유지하고 정상 종료와 미러링을 확인합니다.
- 관리 서버 재시작 후 동일 작업을 계속 추적하고 실제 정지, 관측 불가, 비정상 종료를 구분합니다.
- 시간 경계는 단위 테스트로 확인합니다. 실환경에서 특정 경과 시간을 넘기기 위한 인위적인 감속은 하지 않습니다.
