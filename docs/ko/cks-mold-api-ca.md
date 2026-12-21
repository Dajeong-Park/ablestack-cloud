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

# CKS의 Mold API 인증서 신뢰 관리

Mold에서 새로 생성하는 HTTPS CKS는 관리 서버가 사용하는 공개 Root CA를 받습니다. ISO의 CSI 이미지와 매니페스트를 검증한 뒤, CCM과 CSI의 controller·node 컨테이너에 이 CA를 읽기 전용으로 마운트합니다. HTTPS 연결에는 기존 시스템 CA와 호스트 이름 검증을 함께 사용합니다.

## 기존 클러스터 갱신

Mold의 루트 관리자는 실행 중인 Mold 관리형 클러스터에 `reconcileKubernetesClusterApiTrust` API를 호출할 수 있습니다. 관리 서버가 보관한 제어 노드 연결과 Kubernetes API를 사용하므로, CSI의 Mold API 연결이 이미 끊긴 경우에도 적용할 수 있습니다. 운영자 지정 인수에는 공개 CA 인증서만 포함합니다.

| 인수 | 동작 |
|---|---|
| `id` | 대상 CKS UUID |
| `statusonly=true` | 최근 갱신 상태, CA 번들 해시, 만료 시각과 CSI 등록 수 조회 |
| `usedefaults=true` | 클러스터의 개별 설정을 해제하고 현재 관리 서버 API 주소와 Root CA를 적용 |
| `apiurl` | 해당 클러스터의 Mold API 주소 지정. HTTP와 HTTPS를 지원 |
| `cabundle` | Base64로 인코딩한 PEM CA 번들. 최대 6,528바이트. 공인 CA 체인은 시스템 CA로 검증 가능 |

`apiurl` 또는 `cabundle`을 지정하고 적용에 성공하면 기존 클러스터의 개별 설정으로 저장합니다. 인수를 생략하면 저장한 설정을 다시 적용하고, 개별 설정이 없는 클러스터에는 현재 관리 서버 설정을 적용합니다. 다른 프록시와 기업 PKI는 해당 API 주소를 검증할 수 있는 CA 번들을 지정합니다. 잘못된 CA, 만료, SAN 불일치 및 인증 실패는 변경 적용 전에 반환됩니다.

## 만료 전 교체

1. 최근 적용 결과의 `caNotAfter`와 `serverNotAfter`를 확인합니다. 적용 상태 응답은 검증한 서버 인증서와 번들에 포함된 CA의 만료 시각을 제공합니다.
2. 기존 CA가 유효한 동안 새 CA와 기존 CA를 하나의 PEM 번들로 만들어 대상 CKS마다 적용합니다. 각 비동기 작업이 `Applied` 상태인지와 CSI 노드 등록 수를 확인합니다.
3. Mold 서버 인증서를 새 CA가 발급한 인증서로 전환합니다. 같은 번들로 CA 적용 API를 다시 호출해 HTTPS와 인증 읽기 요청을 재검증하고, 기존 마운트의 데이터와 새 PVC 동작을 확인합니다.
4. 기존 CA를 번들에서 제거해 다시 적용합니다. 관리 서버의 기본 설정이 새 CA를 제공하면 `usedefaults=true`로 복귀할 수 있습니다.

CA 번들 전체의 해시로 변경을 판단하므로 PEM 순서와 중복만 바뀐 경우에는 다시 롤링하지 않습니다. 서버 인증서를 같은 CA로 갱신한 경우에는 CA 번들을 그대로 재검증합니다.

## 만료 후 복구

Mold API 주소에서 현재 사용하는 유효한 인증서를 발급한 CA를 관리 경로에서 확인하고, 그 공개 번들로 `reconcileKubernetesClusterApiTrust`를 다시 실행합니다. 새 인증서와 CA가 실제 HTTPS 및 인증 요청에 성공해야 설정을 반영합니다. 적용 실패 상태는 `statusonly=true`로 조회하고, 일부 Pod 교체만 끝난 경우에는 같은 번들을 다시 적용합니다. PV와 PVC는 그대로 사용하며, 복구 후 기존 마운트의 데이터와 새 PVC 생성을 확인합니다.

## 독립 CSI Helm 설치

Mold 외부에서 CSI Helm 차트를 직접 설치할 때는 운영자가 관리하는 ConfigMap을 CSI 컨트롤러와 노드에 모두 연결합니다. 이름과 네임스페이스는 실제 클러스터에 맞춥니다.

~~~yaml
controller:
  volumes:
    - name: mold-api-ca
      configMap:
        name: mold-api-root-ca
  volumeMounts:
    - name: mold-api-ca
      mountPath: /etc/mold-ca
      readOnly: true
  env:
    - name: SSL_CERT_DIR
      value: /etc/ssl/certs:/etc/pki/tls/certs:/etc/mold-ca
node:
  volumes:
    - name: mold-api-ca
      configMap:
        name: mold-api-root-ca
  volumeMounts:
    - name: mold-api-ca
      mountPath: /etc/mold-ca
      readOnly: true
  env:
    - name: SSL_CERT_DIR
      value: /etc/ssl/certs:/etc/pki/tls/certs:/etc/mold-ca
~~~

자동으로 같은 CA를 참조할 수 있도록 관리형 ConfigMap 전체를 마운트합니다. 독립 설치는 번들 변경 후 controller와 node를 롤링하고 CSI 등록과 PVC 동작을 확인합니다. 일반 HTTP 연결에는 CA 설정이 필요하지 않습니다.
