# Mold KVM 게스트 시계 정책 개선 계획

관련 이슈 [#2160](https://github.com/ablecloud-team/ablestack-cloud/issues/2160)

검토 기준 `ablestack-europa` 커밋 `51d65919248`

현장 조사 2026-12-08, 31번(GFS2)·32번(Ceph RBD)

## 현행 동작

1. `KVMGuru.configureVmOsDescription`은 Mold에 등록된 게스트 OS 표시명을 `VirtualMachineTO.os`에 넣는다. KVM용 OS 매핑이 있으면 그 값은 별도 필드 `platformEmulator`로 전달한다.
2. KVM 에이전트의 `LibvirtStartCommandWrapper`가 도메인을 만들 때 `LibvirtComputingResource.createClockDef`가 `<clock>`을 구성한다. 표시명이 대소문자를 구분하는 `Windows`로 시작하면 RTC는 `localtime`, 타이머는 `hypervclock present='yes'`다. 그 밖의 게스트는 `utc`가 기본이다.
3. 비Windows 게스트는 libvirt 0.9.10 이상에서 시스템 VM이거나 `isGuestPVEnabled` 판정을 통과한 사용자 VM에 `kvmclock`을 명시한다. 이 판정은 OS 표시명과 디스크 모델(IDE 여부)을 이용한다. 이 분기에서 `kvmclock.disable=true`이면 `present='no'`를 출력한다.
4. `localtime`은 호스트의 시간대에 맞춰 부팅 시 RTC를 초기화한다. `kvmclock`과 `hypervclock`은 게스트가 사용할 수 있는 가상 클럭 소스를 제공한다. 가상 클럭 소스를 제공해도 실행 중인 게스트의 시스템 시각과 호스트 시각에 차이가 생길 수 있다.

[KVMGuru](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/server/src/main/java/com/cloud/hypervisor/KVMGuru.java#L211-L225) · [KVM 시작 처리](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/wrapper/LibvirtStartCommandWrapper.java#L92) · [시계 XML 생성](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/LibvirtComputingResource.java#L3963-L3971) · [libvirt 시간 설정](https://libvirt.org/formatdomain.html#time-keeping) · [QEMU Hyper-V 시계](https://www.qemu.org/docs/master/system/i386/hyperv.html#existing-enlightenments)

## 테스트 클러스터 실측

KVM 호스트 6대에서 `virsh dumpxml`로 확인한 활성 도메인을 각 Mold DB의 실행 중인 KVM VM과 이름과 호스트 기준으로 대조했다. 모든 호스트는 libvirt 11.10.0과 QEMU 10.1.0을 사용했고, 시간대는 `Asia/Seoul`, NTP는 동기화 상태였다.

| 활성 도메인 XML | 31번 | 32번 |
| --- | ---: | ---: |
| Windows 사용자 VM · `localtime + hypervclock` | 12 | 4 |
| 비Windows 사용자 VM · `utc + kvmclock` | 38 | 38 |
| 비Windows 사용자 VM · `utc`, 명시 타이머 없음 | 2 | 12 |
| 시스템 VM · `utc + kvmclock` | 5 | 21 |
| 합계 | 57 | 75 |

- 31번의 타이머 미지정 VM 2대는 `Other (64-bit)`였다. 32번의 타이머 미지정 VM 12대 중 10대는 `Other Linux (64-bit)`였다. 그중 한 대는 Guest Agent의 OS 조회 결과 Rocky Linux 9.5였다. XML 생략 시 QEMU와 게스트가 선택하는 실제 clocksource는 게스트에서 확인해야 한다.
- 게스트 시각은 QEMU Guest Agent의 `guest-get-time`으로 읽고 호출 전후 호스트 시각의 중간값과 비교했다. 31번의 Rocky Linux 9.5·10.2 및 Debian 12는 표본 3대 모두 호스트 시각과의 최대 차이가 10ms 이내였다(호출 전후 시각 기준). 32번의 Linux 표본 3대는 각각 약 +47.1초, −7.4초, −7.1초였고 반복 조회에서도 같은 수준이었다. +47.1초 및 −7.4초 표본의 XML에는 `kvmclock`이 명시돼 있었다. 편차 원인과 게스트의 NTP 설정은 후속 조사에서 확인한다.
- Windows 16대에는 QEMU Guest Agent 채널이 설정됐으나 모두 미연결 상태였다. Windows의 시각 오차 및 W32Time 상태와 신규 VM의 최초 부팅, 재개, 복원은 후속 검증 대상이다.

## 실적용 검증 결과

### 32번 실행 중인 Linux 검증 VM에 호스트 시각 적용

Mold DB에서 두 검증용 복제 VM이 실행 중이며 활성 DR/FTCTL 보호, 복제본 연결 및 진행 중인 VM 작업이 없음을 확인했다. NTP가 동기화된 KVM 호스트의 UTC epoch 나노초를 QEMU Guest Agent의 `guest-set-time`에 전달하고, 적용 직전·직후와 경과 후에 `guest-get-time`을 측정했다.

| 대상 | 적용 전 편차 | 적용 결과 | 약 2분 25초 후 |
| --- | ---: | --- | ---: |
| 일반 Linux로 등록된 Rocky Linux 9.5 검증 복제 VM | −7,096.09ms | 성공, −7.37ms | 약 −10.5ms |
| `kvmclock`이 명시된 Rocky Linux 9 검증 복제 VM | 약 −7,443ms | 명령이 허용으로 표시됐으나 호출이 `unsupported`로 실패 | 약 −7,445ms |
| Rocky Linux 9 관측 대조 VM | 약 +47,099ms | 시각 읽기만 수행 | 약 +47,103ms |

두 보정 대상은 QEMU Guest Agent 9.0.0을 보고했고, 테스트 후에도 실행 상태였다. 업스트림 QGA 9.0.0 POSIX 구현은 `/sbin/hwclock`을 실행할 수 없으면 같은 오류를 반환한다. 실패한 VM의 게스트 파일·명령 조회는 비활성 상태여서 실제 바이너리와 권한은 미확인이다. 구현은 `guest-info.enabled`를 사전 조건으로만 사용하고, RPC 응답과 적용 후 편차로 성공을 판단해야 한다. [QGA 9.0.0 POSIX 구현](https://github.com/qemu/qemu/blob/v9.0.0/qga/commands-posix.c#L145-L217)

### 31·32번에서 실제 libvirt VM을 부팅한 XML 비교

각 클러스터의 x86_64 KVM 호스트에서 네트워크와 영구 디스크가 없는 격리 VM을 6개 프로필로 실제 부팅했다. Linux 커널에서 선택된 부팅 초기 clocksource와 QEMU 가상 RTC를 확인하고, Linux 프로필에서는 게스트 시각을 8초 뒤로 이동한 뒤 10초 동안 측정했다.

| 적용한 XML | 31번·32번에서 확인한 동작 |
| --- | --- |
| UTC, `kvmclock` 생략 | 부팅 초기 `kvm-clock` 선택, 시스템 시각 편차 약 9~10초 유지 |
| UTC, `kvmclock present='yes'` | 부팅 초기 `kvm-clock` 선택, 시스템 시각 편차 약 9~10초 유지 |
| UTC, `kvmclock present='no'` | 부팅 초기 `tsc-early` 선택, 시스템 시각 편차 약 9~10초 유지 |
| Windows용 `localtime + hypervclock` | 가상 RTC가 호스트 시간대(UTC+9)를 사용 |
| Windows용 `utc + hypervclock` | 가상 RTC가 UTC를 사용 |
| Windows용 `timezone=America/Los_Angeles + hypervclock` | 가상 RTC가 지정 시간대(측정일 UTC−8)를 사용 |

Linux에서 `kvmclock` 명시는 타이머 제공을 제어하는 정책으로 적용한다. 두 호스트의 기본값도 `kvm-clock`이었으며, 어떤 타이머 조합도 인위적으로 만든 시스템 시각 편차를 보정하지 않았다. Windows 행은 같은 격리 실험에서 **가상 RTC 값**을 검증한 결과다. 실제 Windows OS의 부팅 시각과 W32Time 검증은 구현 완료 기준으로 유지한다. 실험 VM 12대는 검증 후 정리했다.

## `kvmclock.disable` 설정과 적용 시점

- 파일은 **각 KVM 호스트의 `/etc/cloudstack/agent/agent.properties`**다. Mold 에이전트 설정이며, 테스트 클러스터의 서비스 이름은 `mold-agent.service`다. 31·32번의 6개 호스트 모두 파일과 실행 중인 서비스가 있었고 활성 `kvmclock.disable` 항목은 없었다. 기본값은 `false`다. [기본 설정](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/agent/conf/agent.properties#L262-L264) · [에이전트 설정 읽기](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/agent/src/main/java/com/cloud/agent/properties/AgentPropertiesFileHandler.java#L44-L68)
- 호스트 단위로 호환 조치가 필요하면 파일에 `kvmclock.disable=true`를 설정한다. `systemctl restart mold-agent`로 값을 다시 읽고, Mold에서 VM을 중지한 뒤 시작해 도메인 XML을 다시 생성하면 적용 대상에 `<timer name='kvmclock' present='no'/>`가 나온다. 에이전트 재시작 자체는 실행 중인 VM의 XML을 변경하지 않는다. `libvirtd.conf`와 `qemu.conf`는 이 옵션을 읽는 경로가 아니다. 이번 검증에서는 호스트 설정을 읽고 격리 VM의 XML에서 `present='no'` 동작을 확인했다. [초기화 시 옵션 읽기](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/LibvirtComputingResource.java#L1726-L1732)
- 현행 에이전트는 `createClockDef`에서 `kvmclock`을 추가하는 분기에 들어갈 때만 이 값을 적용한다. 따라서 타이머 태그를 생략하던 `Other Linux`에는 현행 코드가 비활성 설정을 출력하지 못한다. 개선 후에는 명시적으로 Linux로 분류된 지원 게스트에도 같은 호스트 옵션을 적용한다. [현행 XML 분기](https://github.com/ablecloud-team/ablestack-cloud/blob/51d65919248d2b3c108cfc783bcf166e75926de5/plugins/hypervisors/kvm/src/main/java/com/cloud/hypervisor/kvm/resource/LibvirtComputingResource.java#L3963-L3971)

## 구현 순서

### 1. 게스트 OS와 RTC 계약을 명시한다

관리 서버가 Mold의 게스트 OS 카테고리와 이미지에 지정된 RTC 설정으로 정책을 결정하고 KVM 에이전트에 전달한다. 기존의 OS 표시명은 호환 입력으로 사용할 수 있게 한다. 디스크 버스가 IDE·VirtIO·SCSI로 바뀌어도 같은 OS와 가상 하드웨어 조건에서는 같은 타이머 정책을 선택한다.

| 대상 | 기본 RTC | 타이머와 적용 조건 |
| --- | --- | --- |
| Windows 사용자 VM | `localtime` | 지원하는 x86 KVM에서 `hypervclock`. UTC RTC로 준비된 Windows와 가져온 이미지에는 명시적 RTC 설정을 검토한다. |
| 확인된 Linux 사용자 VM | `utc` | 지원하는 가상 하드웨어와 아키텍처에서 `kvmclock`. `Other Linux`처럼 Linux로 지정된 일반 분류도 포함한다. |
| 시스템 VM | `utc` | 현재 시스템 VM의 `kvmclock` 적용 조건을 회귀 검증한다. |
| 레거시·미확인 게스트 | 기존 호환 기본값 | 명시적인 OS 또는 이미지 설정이 생길 때까지 기존 타이머 선택을 적용한다. |

- Windows RTC 설정 후보는 호스트 시간대 기준, UTC, 또는 이미지에 지정한 IANA 시간대다. `Asia/Seoul`의 정상 동작 외에 호스트·게스트 시간대가 다른 경우와 DST 전환을 검증한다. 기존 가져오기 경로에서 원본 RTC 정보를 신뢰할 수 있는 경우의 상속 규칙을 먼저 확인한다.
- 기존 에이전트 옵션 `kvmclock.disable`을 정책에서 존중한다. 지원 여부는 libvirt·QEMU와 CPU 아키텍처에 맞춰 검증한다. `rtc`·`pit`·`hpet` 옵션은 재현 가능한 문제와 지원 버전 근거가 있는 경우에 추가한다.
- 새 정책 필드를 전달한다면 구버전 관리 서버와 에이전트 조합에서 누락된 필드를 처리하는 경로를 단위 테스트한다. 기존 VM의 전환 시점은 관리자가 선택하는 재정의 또는 중지 후 시작으로 설계하고, 라이브 마이그레이션에서는 전달받은 RTC 의미를 보존한다.

### 2. 시각 오차를 진단하고 검증된 보정 경로를 적용한다

- 32번의 실측 사례에서 Linux의 실제 clocksource, `chronyc tracking/sources` 또는 동등한 시간 동기화 상태, 기준 서버 도달성, 최근 VM 중단·마이그레이션 이력을 함께 확인한다. Windows는 `w32tm /query /status`와 `/source`로 AD 또는 NTP 원본을 확인한다.
- 정상 운용은 게스트 chrony/NTP와 W32Time/AD를 기준으로 검증한다. VM 일시정지/재개와 메모리 상태 복원 이후 장시간 차이가 재현되면, 호스트 시각을 신뢰하도록 명시적으로 설정한 VM을 대상으로 QEMU Guest Agent 보정을 적용한다.
- 보정을 구현할 경우 호스트 NTP 정상 여부, 게스트 에이전트 연결 및 명령 허용, 편차 임계값과 정정 방향, 게스트의 시간 정책, 이벤트 중복 여부를 먼저 확인한다. 타임아웃을 둔 비동기 호출로 RPC 응답과 재측정 편차를 함께 기록한다. 지원 목록에 노출됐어도 실제 호출이 `unsupported`를 반환하면 보정 미적용으로 처리한다. Windows를 포함한 지원 게스트에는 명시적인 UTC epoch 값을 전달하는 방식을 검증한다. 에이전트 미설치·미연결·명령 비허용 시에는 보정 생략 상태를 기록하고 VM 작업의 성공 여부는 원래 작업의 결과로 판단한다.

[QEMU Guest Agent `guest-get-time`·`guest-set-time`](https://www.qemu.org/docs/master/interop/qemu-ga-ref.html#command-guest-set-time) · [Windows Time Service](https://learn.microsoft.com/en-us/windows-server/networking/windows-time-service/windows-time-service-top)

### 생성할 XML

| 대상 | `<clock>`과 타이머 |
| --- | --- |
| 지원되는 x86 KVM의 Linux·`Other Linux`·Linux 기반 시스템 VM | `<clock offset='utc'><timer name='kvmclock' present='yes'/></clock>` |
| 위 게스트에 호스트 호환 조치 적용 | `<clock offset='utc'><timer name='kvmclock' present='no'/></clock>` |
| Windows 기본 | `<clock offset='localtime'><timer name='hypervclock' present='yes'/></clock>` |
| UTC RTC로 구성된 Windows | `<clock offset='utc'><timer name='hypervclock' present='yes'/></clock>` |
| 로컬 RTC가 특정 시간대인 Windows | `<clock offset='timezone' timezone='Asia/Seoul'><timer name='hypervclock' present='yes'/></clock>`에서 시간대를 이미지 설정으로 지정 |
| 일반 `Other` 또는 타이머 미지원 Linux 호스트 | `<clock offset='utc'/>` |

## 완료 기준

| 검증 범위 | 확인 항목 |
| --- | --- |
| OS·XML 단위 테스트 | Windows 11/Server, Rocky·Debian·Ubuntu, 일반 Linux, 레거시·미확인, 시스템 VM, 대소문자·사용자 지정 카테고리, 호스트 타이머 비활성화, RTC 재정의, 혼합 에이전트 버전. 생성한 XML의 타이머와 속성값 및 중복 여부를 확인한다. |
| 31번 GFS2·32번 RBD 최초 부팅 | Mold 템플릿과 ISO로 신규 VM을 생성하고 가져온 Windows/UTC 이미지도 포함한다. `virsh dumpxml`, 게스트 clocksource, 게스트 시각과 시간 원본을 대조한다. 호스트·게스트 시간대가 달라도 의도한 RTC 해석이 적용되는지 확인한다. |
| VM 라이프사이클 | 중지 후 시작, 재부팅, 일시정지/재개, 메모리 상태 복원, 지원하는 경로의 라이브 마이그레이션 전후 RTC 정책과 게스트-호스트 편차를 기록한다. 31·32 간 DR 복구에서는 대상 호스트의 시간대와 시간 원본 조건을 함께 확인한다. |
| 시각 수렴과 예외 | 통제된 실험실에서 호스트와 게스트 시간 원본이 정상인 경우 안정화 후 편차 1초 이내를 검증 목표로 잡는다. 중단 후 편차는 재개 직후와 60초 경과 시점에 기록한다. 보정 기능을 적용하는 경우 이전·이후 편차, 허용 조건을 만족하지 않았을 때의 생략 및 중복 이벤트에서의 동작을 검증한다. |
| 적용과 되돌리기 | 영향받는 Maven 모듈만 WSL ext4에서 빌드·테스트한다. 테스트 클러스터에서 변경 배포 전후를 비교하고 기존 VM과 시스템 VM까지 확인한다. 문제가 있으면 에이전트 설정 또는 변경 빌드를 되돌리고, 검증 VM을 다시 시작해 이전 XML과 시각 동작을 확인한다. |
