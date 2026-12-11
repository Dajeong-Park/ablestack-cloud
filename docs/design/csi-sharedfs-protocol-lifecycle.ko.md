# ABLESTACK CSI의 SharedFS 프로토콜 선택형 프로비저닝 설계

[Epic #2197](https://github.com/ablecloud-team/ablestack-cloud/issues/2197) · [설계 및 구현 이슈 #2212](https://github.com/ablecloud-team/ablestack-cloud/issues/2212)

## 목표와 사용자 계약

운영자는 StorageClass에서 NFS, SMB/CIFS, iSCSI 또는 NVMe-oF를 선택한다. 애플리케이션 사용자는 그 StorageClass를 지정한 PVC를 만든다. ABLESTACK CSI의 기존 provisioner인 `csi.cloudstack.apache.org`가 Mold SharedFS 인스턴스와 PVC 전용 DATA 볼륨을 생성하고, 선택한 프로토콜의 접근점과 권한을 구성한다. Kubelet은 같은 CSI 드라이버를 호출해 Pod에 볼륨을 연결한다. 최초 수용 시험은 PVC에 대응하는 SharedFS와 접근점이 비어 있는 상태에서 시작한다.

운영자가 일회성으로 승인할 값은 CKS 클러스터·프로젝트가 사용할 zone, 스토리지망, SharedFS 컴퓨트 오퍼링, DATA 디스크 오퍼링, 프로토콜 및 인증 프로파일이다. Mold는 이 값을 스토리지 정책 ID 아래에 관리한다. PVC별 인스턴스, DATA 볼륨, export·share·target, ACL과 인증 정보는 프로비저닝 과정에서 생성한다. 최초 구현에서 PVC 한 개에 SharedFS 인스턴스와 DATA 볼륨을 각각 하나씩 할당하고, 같은 PVC의 재시도는 기존 인스턴스를 이어서 구성한다.

GFS2와 RBD는 물리 스토리지 풀 선택이며 NFS, SMB, iSCSI와 NVMe-oF는 그 DATA를 Kubernetes 노드에 전달하는 프로토콜이다. SharedFS의 DATA 풀은 Mold가 해당 프로토콜과 오퍼링 조합을 검증한 뒤 배치한다. 기존 GFS2·RBD StorageClass의 VM 디스크 attach 계약과 기존 PV 핸들은 그대로 유효하다.

## StorageClass와 지원 모드

| StorageClass 예시 | `protocol` | PVC 모드 | Mold가 만들 접근점 | CSI 노드 연결 |
|---|---|---|---|---|
| `mold-sharedfs-nfs` | `nfs` | `Filesystem` / `ReadWriteMany` | NFSv4.1 export와 허용 노드 IP ACL | `mount.nfs`, POSIX UID/GID, root squash |
| `mold-sharedfs-smb` | `smb` | `Filesystem` / `ReadWriteMany` | SMB3 share, 전용 서비스 계정과 share ACL | `mount.cifs`와 PVC 전용 인증 정보 |
| `mold-sharedfs-iscsi` | `iscsi` | `Block` 또는 `Filesystem` / `ReadWriteOnce` | 대상 IQN, LUN, initiator IQN ACL과 CHAP | `iscsiadm` 로그인, 지정 LUN 식별 |
| `mold-sharedfs-nvmeof` | `nvmeof` | `Block` 또는 `Filesystem` / `ReadWriteOnce` | NVMe/TCP subsystem, namespace, host NQN ACL과 DH-HMAC-CHAP | `nvme-cli` 연결, 지정 namespace 식별 |

첫 검증 범위는 192의 Linux amd64/KVM 노드다. 파일 모드는 서버가 관리하는 파일시스템을 마운트한다. 블록의 `Filesystem` 모드는 노드에서 확인된 빈 장치를 한 번 포맷하고, `Block` 모드는 장치를 Pod의 `volumeDevices`에 전달한다. 블록 다중 쓰기의 지원 조건은 클러스터 파일시스템, 예약 및 장애 시 펜싱 검증이다.

아래 파라미터와 정책 ID는 구현할 API 계약의 예시다. PVC를 만들 때 해당 프로토콜의 StorageClass 이름을 지정한다. `WaitForFirstConsumer`에서 선택된 노드의 토폴로지와 정책 zone이 일치해야 한다.

```yaml
apiVersion: storage.k8s.io/v1
kind: StorageClass
metadata:
  name: mold-sharedfs-nvmeof
provisioner: csi.cloudstack.apache.org
parameters:
  csi.cloudstack.apache.org/backend: sharedfs
  csi.cloudstack.apache.org/protocol: nvmeof
  csi.cloudstack.apache.org/storage-policy-id: "<Mold에서 승인한 정책 UUID>"
reclaimPolicy: Delete
volumeBindingMode: WaitForFirstConsumer
allowVolumeExpansion: false
---
apiVersion: v1
kind: PersistentVolumeClaim
metadata:
  name: app-data
spec:
  storageClassName: mold-sharedfs-nvmeof
  accessModes: [ReadWriteOnce]
  volumeMode: Block
  resources:
    requests:
      storage: 20Gi
```

## 생성부터 마운트까지

```mermaid
flowchart LR
    A["PVC와 StorageClass"] --> B["ABLESTACK CSI Controller"]
    B --> C["Mold의 PVC 소유권 등록"]
    C --> D["SharedFS VM과 전용 DATA 생성"]
    D --> E["프로토콜의 접근점 구성 및 상태 확인"]
    E --> F["ControllerPublishVolume에서 노드 권한 적용"]
    F --> G["NodeStageVolume에서 마운트 또는 블록 연결"]
    G --> H["NodePublishVolume에서 Pod에 전달"]
```

| CSI 호출 | 처리와 완료 조건 |
|---|---|
| `CreateVolume` | 요청 용량, 프로토콜, PVC 식별자, 정책과 zone을 검증한다. Mold가 SharedFS VM과 DATA 볼륨을 만든 뒤 접근점과 실제 용량을 조회한다. 접근점은 초기 차단 상태로 등록한다. 준비 완료 후에만 PVC에 대응하는 핸들과 토폴로지를 반환한다. |
| `ControllerPublishVolume` | `nodeId`가 같은 클러스터의 승인된 노드인지 확인하고 노드 IP, initiator IQN 또는 host NQN에 맞는 접근권을 적용한다. 파일 볼륨은 요청한 워커별 권한이 데이터 경로에 적용된 뒤 연결 정보를 반환하고, 블록 볼륨은 이전 노드의 쓰기 권한과 세션이 해제되거나 펜싱된 뒤 새 노드를 승인한다. |
| `NodeStageVolume` / `NodePublishVolume` | 노드의 스토리지 네트워크에서 파일 마운트 또는 블록 연결을 수행한다. 블록은 예상 장치 ID와 용량을 검증하고, 파일은 마운트 원본을 확인한다. 같은 노드의 여러 Pod는 공통 staging을 재사용한다. |
| `NodeUnpublishVolume` / `NodeUnstageVolume` / `ControllerUnpublishVolume` | 마지막 참조가 해제되면 마운트나 세션을 정리한다. 이어서 해당 노드에 대한 접근권을 회수한다. 서버와 노드가 관측한 연결 상태가 불명확하면 이를 기록하고 안전한 재연결 조건을 확인한다. |
| `DeleteVolume` | Kubernetes의 `Delete` 정책에 따라 PVC가 소유한 Share/Export 또는 LUN/Namespace, ACL, 인증 정보, DATA 볼륨과 SharedFS를 회수한다. `Retain`이면 원본과 소유권 기록을 보존한다. |

### Mold에 재사용할 구성 단계

Mold에 CSI 전용 수명주기 API를 추가한다. 가칭 `createCsiSharedFsVolume`, `getCsiSharedFsVolume`, `publishCsiSharedFsVolume`, `unpublishCsiSharedFsVolume`, `deleteCsiSharedFsVolume`이다. CSI 키에는 이 계약의 호출 권한을 부여한다. Mold가 클러스터에 발급한 키, 계정·프로젝트, 노드 소속과 스토리지 정책의 사용 권한을 검증하고 기존 SharedFS·Storage Service 구성 서비스를 호출한다.

공통 흐름은 `createSharedFileSystem`과 `enableStorageServiceProtocol`에 대응한다. 서버에서 프로토콜별 사전검사와 실제 구성 관측을 자동으로 수행한다.

| 프로토콜 | 기존 Mold 구성 서비스에 대응하는 단계 |
|---|---|
| NFS | `createStorageNfsExport`로 전용 DATA에 export를 만든다. `createStorageNfsAcl`로 허용 노드를 반영한다. |
| SMB | `createStorageSmbShare`와 `createStorageSmbAcl`로 전용 share와 로컬 서비스 계정을 구성한다. 초기 인증 프로파일은 SMB3의 인증된 로컬 계정이다. |
| iSCSI | `createStorageIscsiTarget`에 전용 DATA와 LUN을 지정한다. `createStorageIscsiAcl`에 노드 IQN과 CHAP을 적용한다. |
| NVMe-oF | `prepareStorageServiceNvmeOfVm`으로 NVMe/TCP의 `KERNEL_NVMET` 프로파일을 확인한다. `createStorageNvmeOfSubsystem`, `createStorageNvmeOfNamespace`, `createStorageNvmeOfHostAcl`로 subsystem·namespace·접근권을 구성한다. |

## 소유권, 재시도와 안전한 회수

- Mold는 `cluster UUID + PVC UID`에 유일 제약을 두고, 네임스페이스·프로젝트, 요청 지문, 정책 버전, 프로토콜, SharedFS UUID, DATA UUID, 접근점 UUID, 단계별 작업 ID를 저장한다. 기존 CSI 외부 프로비저너의 `pvc-<UID>` 이름과 요청 메타데이터를 검증해 기록과 대조한다.
- 상태는 `Requested → CreatingSharedFS → ConfiguringProtocol → Ready`와 `Deleting → Deleted`로 기록한다. 승인된 노드, 연결 ID와 해제 상태는 볼륨의 노드별 기록으로 관리한다. 필요한 경우 `RecoveryRequired`로 전환하고 마지막으로 확인된 자원과 오류를 노출한다.
- 같은 키와 요청 지문으로 재시도하면 저장된 SharedFS와 작업 ID를 조회하고 미완료 단계부터 이어간다. 사양이 다른 요청은 충돌로 처리한다. CSI 요청 시간이 끝나도 백엔드 작업은 추적할 수 있다. 진행 중에는 같은 요청을 재시도할 수 있는 상태를 반환한다. CSI `volumeHandle`에는 관리 볼륨의 ID만 넣어 서버 주소나 자격증명 변경과 분리한다.
- Mold가 인증한 CKS 노드와 승인된 스토리지망에만 연결 정보를 전달한다. SMB, CHAP과 DH-HMAC-CHAP 비밀은 권한과 수명주기가 제한된 Kubernetes Secret에서 CSI Stage 요청으로 전달하며, 일반 PV 속성·ISO·로그에는 식별자만 기록한다. 삭제 판단은 CSI 핸들과 서버가 보관한 소유권 및 연결 상태를 함께 확인해 내린다.
- PVC 요청 용량은 전용 DATA 볼륨과 LUN 또는 namespace 크기에 반영한다. 파일 프로토콜은 전용 DATA의 용량을 기준으로 PV 용량을 기록하며, 지원되는 export·share quota는 그 PVC 전용 리소스에 적용한다. Kubernetes 용량 표기와 사용량 제한의 결과를 각 프로토콜에서 별도로 확인한다.

## 폐쇄망 배포와 수용 시험

기존 CSI 선택형 ISO에 동일 드라이버의 controller·node 이미지와 digest를 고정한다. 노드 구성에는 `mount.nfs`, `mount.cifs`, iSCSI initiator, `nvme-cli` 및 대응 커널 기능을 포함한다. 노드 스토리지 세션은 호스트 스토리지 네트워크에서 연다. Mold가 SharedFS VM을 배치할 때는 선택한 프로토콜에 필요한, 사전 검증된 서명 런타임을 사용한다. CKS 생성 시 해당 이미지와 호스트 의존성을 미리 반입하고, StorageClass가 참조한 프로파일의 기능을 할당 전에 점검한다.

| 검증 축 | 192 수용 기준 |
|---|---|
| 자동 생성·연결 | 프로토콜별 초기 상태에서 PVC를 선언한다. SharedFS VM·DATA·접근점·ACL이 자동으로 생기고, 결과 PV의 드라이버가 `csi.cloudstack.apache.org`이며 Pod가 해당 데이터를 사용할 수 있는지 확인한다. |
| 파일 RWX | NFS와 SMB 각각에서 두 워커가 동시 마운트하고 교차 읽기·쓰기와 체크섬을 검증한다. 미승인 노드·인증 주체의 접근을 거부한다. |
| 블록 RWO | iSCSI와 NVMe/TCP 각각에서 raw Block과 Filesystem을 검증한다. IQN/LUN 또는 NQN/NSID와 실제 장치가 일치하고, 다른 노드로 이동할 때 이전 쓰기 세션이 해제됐는지 확인한다. |
| 장애·복구 | 단계별 응답 유실, 컨트롤러 재시작, 인증 실패 및 중복 PVC 요청을 주입한다. 같은 소유권 아래 구성 자원이 하나씩 유지되고 사용자 자원에 영향이 없는지 대조한다. |
| 회수·회귀 | 네 프로토콜의 Retain·Delete, 기존 GFS2·RBD RWO, CSI 자동 설치, 외부 차단과 패키지 오프라인 사용을 검증한다. |

구현은 Mold의 공통 수명주기·소유권 API, 같은 CSI의 파일 연결 경로, 블록 세션 경로, ISO 및 192 통합 검증으로 나눈다. 스냅샷·복제·확장 지원은 프로토콜별 데이터 일관성과 장애 복구 시험을 거쳐 StorageClass에 반영한다.

[Mold 프로토콜과 권한 모델](../../api/src/main/java/org/apache/cloudstack/storage/dataservice/StorageServiceInstance.java) · [CSI v1.9 RPC 계약](https://github.com/container-storage-interface/spec/blob/v1.9.0/spec.md) · [Kubernetes PV 접근 모드](https://kubernetes.io/docs/concepts/storage/persistent-volumes/#access-modes)
