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

# DR 관리 모듈 부분 배포

설치된 Mold JAR에 변경한 클래스와 필요한 Spring 리소스만 올릴 때 사용합니다. 애플리케이션을 중지하기 전에 서버의 설치 기준선, 실제 Java 클래스·멤버, Spring bean, DB 스키마와 여유 공간을 검사합니다.

| 서버 역할 | 기본 검사 |
| --- | --- |
| source-relay | FTCTL 원격 중계 및 역방향 내보내기 bean과 클래스, FTCTL 스키마, 등록된 중계 API와 인증된 Mold 탐색 |
| target | 중계 검사를 포함해 DR 계획, 복구 대상 구성과 상태 반영 bean, DR 테이블·열, DR 사이트와 계획 조회 API 및 실제 메뉴 |

## 준비

1. 변경 Cloud Maven 모듈을 WSL ext4에서 빌드합니다. 함께 변경된 클래스와 내부 클래스, Spring 리소스 및 필요한 모듈 간 의존성을 확인합니다.
2. 관리 서버에서 원본 JAR SHA256을 구하고 개인 권한의 새 배포 디렉터리를 만듭니다. 빌드 클래스는 패키지 경로 그대로 해당 디렉터리의 payload 아래에 복사합니다.
3. 아래 형식으로 manifest.json을 작성하고 드라이버의 Python 파일 및 DrModulePreflight.java와 함께 서버 배포 디렉터리에 전송합니다. 선택한 UI 산출물은 ui 디렉터리에 둡니다. 기존 config.json의 심볼릭 링크와 WEB-INF, META-INF는 보호합니다. index.html은 자산을 반영한 후 교체합니다.

~~~json
{
  "version": 1,
  "role": "target",
  "baseline_sha256": "<설치 JAR의 64자리 SHA256>",
  "entries": {
    "com/cloud/dr/adapter/ftctl/FtctlDrRuntimeProjectionAdapter.class": "<빌드 파일의 64자리 SHA256>"
  },
  "additions": [],
  "classes": [],
  "beans": {},
  "schema": ["dr_export_backing_receipt.fingerprint"]
}
~~~

- additions에는 기존 JAR에 없는 항목을 정확히 적습니다. classes에는 리플렉션 방식으로 읽는 의존 클래스가 있다면 JVM 패키지 경로 형식으로 적습니다.
- beans에는 대상 Spring 컨텍스트 경로와 필수 bean ID 및 클래스명을 적습니다. 필수 스키마는 table.column 형식을 사용합니다. 스키마 검사는 관리 서버에서 로컬 DB의 열 정의를 읽습니다.
- UI를 배포할 경우 index.html과 해당 빌드의 정적 자산을 함께 준비합니다. config.json, WEB-INF, META-INF는 UI 배포 디렉터리의 입력에서 제외합니다.

## 사전 검사와 배포

관리 서버에서 사전 검사를 실행합니다. 설치 JAR과 웹앱은 그대로 유지됩니다.

~~~bash
python3 "$STAGE/dr-module-overlay.py" remote --stage "$STAGE" --jar "$MOLD_JAR"
~~~

WSL에서 Playwright와 Chromium을 준비하고 Mold 관리자 계정을 프로세스 환경에 전달합니다. DR_MOLD_PW는 비밀번호이고 DR_MOLD_USER와 DR_MOLD_DOMAIN의 기본값은 admin 및 /입니다. 시스템의 Node가 Playwright를 찾지 못하면 DR_PLAYWRIGHT_MODULE에 이미 설치된 모듈 경로를 지정합니다. 일반 SSH 인증을 사용하며 원격 배포 디렉터리는 사전 검사와 동일한 위치를 사용합니다.

~~~bash
python3 tools/build/dr-module-overlay.py operator \
  --host "$MOLD_SSH" --remote-stage "$STAGE" --jar "$MOLD_JAR" \
  --url "$MOLD_URL/client/"
~~~

동일 서버의 도구 실행을 잠그고 설치 파일의 SHA256을 교체 직전에 다시 확인합니다. 백업과 임시 JAR, UI 및 로그에 필요한 용량을 파일시스템별로 합산합니다. 건강 검사는 Mold 활성, /client/, 해당 실행의 시작 로그, 인증된 API와 메뉴를 확인합니다. 입력을 닫거나 확인이 실패하면 백업 JAR 및 이번 배포가 수정한 정적 자산을 복원합니다. 배포 중 다른 관리자가 같은 파일을 바꾼 경우 외부 변경을 보존하고 충돌을 기록합니다.

배포 결과는 서버 배포 디렉터리의 deployment.jsonl과 backup에서 확인합니다. COMMITTED가 정상 완료 상태입니다. ROLLED_BACK은 기존 JAR SHA256과 서비스 복원을 확인했다는 뜻입니다. 롤백이 충돌한 경우 서비스 상태, 현재 파일, 백업 경로를 점검한 뒤 해당 파일을 별도로 처리합니다.
