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

# FT 재보호 완료 및 관측 기준 (#2313, #2319)

재보호 요청의 성공은 작업 접수를 뜻한다. 동일한 보호 쌍과 실행 호스트, 보조 호스트 및 VM, 이전 세대와 구별되는 새 세대, 일치하는 작업 ID를 지속적으로 확인한다. 관리 서버 재시작 후에도 기존 관측 기록을 사용한다.

|상태|근거와 동작|
|---|---|
|pending|FTCTL 작업이 실행 중이다. 보고된 전송량이 없으면 수치 미제공으로 표시한다.|
|paused|대상 피어에서 원본 VM 내보내기와 대상 경로가 모두 일치하는 qemu-img convert가 연속 관측에서 같은 PID, 시작 시점, CPU 스케줄링 횟수로 커널 정지 상태(T)에 있다. 재개하면 다시 실행 상태를 표시한다.|
|confirming|작업이 정상 종료되어 보조 VM 실행과 보호 상태를 대조하고 있다.|
|unknown|신뢰할 수 있는 현재 작업 상태를 확인할 수 없다. 조회를 계속한다.|
|mismatch|보호 쌍이나 세대가 달라져 완료를 확정할 수 없다.|
|failed|현재 작업 또는 전송이 명시적으로 실패했다. 확인된 오류를 표시한다.|

작업이 정상 종료되고 원본이 활성 측이며 colo_running, mirroring, active, clear, 피어의 보조 VM 실행을 확인하면 완료 이력을 남기고 관측 기록을 정리한다. 기존 cloud.ftctl.mirror.stall.seconds, cloud.ftctl.mirror.review.seconds 및 cloud.ftctl.mirror.unreachable.seconds는 판정에 사용하지 않는다. 기존 값은 데이터베이스에 남아 있을 수 있다. 에이전트 조회 기한과 FTCTL 내부의 개별 작업 안전 제한은 별도로 유지한다.

피어 관측은 읽기 전용이다. 프로세스 소실, 통신 지연, 디스크 I/O 대기 또는 전송량 미제공만으로 정지나 실패를 판정하지 않는다. 작업 자체가 사라지고 엔진이 종료 결과를 보고하지 않는 경우 운영자가 런타임을 확인해야 한다. 이 관측 경로는 승격이나 펜싱을 실행하지 않는다.
