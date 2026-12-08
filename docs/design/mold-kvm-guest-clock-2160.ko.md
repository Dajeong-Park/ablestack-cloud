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
- 기존 Windows 16대의 Guest Agent 채널은 모두 미연결 상태였다. 별도의 템플릿 기반 Windows VM에서 최초 부팅, 게스트 내부 시각과 라이브 마이그레이션을 검증했다. 재개와 복원은 후속 검증 대상이다.

## 실적용 검증 결과

### 32번 실행 중인 Linux 검증 VM에 호스트 시각 적용

Mold DB에서 두 검증용 복제 VM이 실행 중이며 활성 DR/FTCTL 보호, 복제본 연결 및 진행 중인 VM 작업이 없음을 확인했다. NTP가 동기화된 KVM 호스트의 UTC epoch 나노초를 QEMU Guest Agent의 `guest-set-time`에 전달하고, 적용 직전·직후와 경과 후에 `guest-get-time`을 측정했다.

| 대상 | 적용 전 편차 | 적용 결과 | 약 2분 25초 후 |
| --- | ---: | --- | ---: |
| 일반 Linux로 등록된 Rocky Linux 9.5 검증 복제 VM | −7,096.09ms | 성공, −7.37ms | 약 −10.5ms |
| `kvmclock`이 명시된 Rocky Linux 9 검증 복제 VM | 약 −7,443ms | 명령이 허용으로 표시됐으나 호출이 `unsupported`로 실패 | 약 −7,445ms |
| Rocky Linux 9 관측 대조 VM | 약 +47,099ms | 시각 읽기만 수행 | 약 +47,103ms |

두 보정 대상은 QEMU Guest Agent 9.0.0을 보고했고, 테스트 후에도 실행 상태였다. 업스트림 QGA 9.0.0 POSIX 구현은 `/sbin/hwclock`을 실행할 수 없으면 같은 오류를 반환한다. 원본의 허용 목록과 실행 바이너리를 읽기 전용으로 확인하고 복제 VM에서 동일 오류를 재현했다. 아래 Rocky Linux 항목을 참고한다. 구현은 `guest-info.enabled`를 사전 조건으로만 사용하고, RPC 응답과 적용 후 편차로 성공을 판단해야 한다. [QGA 9.0.0 POSIX 구현](https://github.com/qemu/qemu/blob/v9.0.0/qga/commands-posix.c#L145-L217)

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

Linux에서 `kvmclock` 명시는 타이머 제공을 제어하는 정책으로 적용한다. 두 호스트의 기본값도 `kvm-clock`이었으며, 어떤 타이머 조합도 인위적으로 만든 시스템 시각 편차를 보정하지 않았다. Windows 행은 같은 격리 실험에서 **가상 RTC 값**을 검증한 결과다. 실제 Windows Server 2022의 부팅 시각과 W32Time은 아래 라이브 마이그레이션 시험에서 별도로 확인했다. 실험 VM 12대는 검증 후 정리했다.

## Ubuntu·Windows 실적용 라이브 마이그레이션

Mold의 Ubuntu 24.04, Rocky Linux 9.5 및 Windows Server 2022 템플릿에서 복제한 일회용 VM에 아래 XML을 적용했다. 검증용 공유 NFS와 격리 네트워크에서 libvirt 라이브 마이그레이션을 수행했다. 호스트 NTP 서버를 격리 네트워크의 동일 주소로 제공해 Ubuntu 내부의 UTC·clocksource·NTP와 Windows 내부의 UTC·시간대·`w32tm /query /source`·`/status`를 전후 대조했다. 이 범위는 **시계 태그와 게스트 시간 동작**이며 Mold UI 호출 및 GFS2/RBD 데이터 경로 검증은 별도다.

| 클러스터와 게스트 | 실제 적용한 시계 XML | 라이브 마이그레이션 후 결과 |
| --- | --- | --- |
| 31번 Ubuntu, 호스트 1 → 2 | `utc + kvmclock present='yes'` | XML 동일, `kvm-clock` 및 NTP 동기화 유지 |
| 32번 Ubuntu, 호스트 2 → 3 | `utc + kvmclock present='yes'` | XML 동일, `kvm-clock` 및 NTP 동기화 유지 |
| 31번 Rocky Linux, 호스트 1 → 2 | `utc + kvmclock present='yes'` | XML 동일, `kvm-clock` 유지. 이동 후 오차 복구 시험도 수행 |
| 32번 Rocky Linux, 호스트 2 → 3 | `utc + kvmclock present='yes'` | XML 동일, `kvm-clock` 유지. 이동 후 오차 복구 시험도 수행 |
| 31번 Windows, 호스트 1 → 2 | `localtime + hypervclock present='yes'` | XML 유지. Seoul 호스트와 Pacific 이미지의 해석이 달라 약 +16시간 차이가 유지됐고 W32Time이 필요한 변경 폭이 너무 크다고 응답 |
| 31번 Windows, 호스트 1 → 2 | `utc + hypervclock present='yes'`, 게스트 복제본 `RealTimeIsUniversal=1` | XML 유지. W32Time이 시험 NTP 원본으로 동기화했고 마지막 성공 시각이 이동 전 12:46:00 → 이동 후 12:46:17 KST로 갱신 |
| 32번 Windows, 호스트 2 → 3 | `timezone='America/Los_Angeles' + hypervclock present='yes'` | XML 유지. 첫 콜드 부팅에서 약 −1시간 편차가 났다. W32Time 수렴 후 이동 전후 Leap Indicator 0을 확인했고 마지막 성공 시각이 12:49:12 → 12:49:28 KST로 갱신 |

- 두 Windows 원본 템플릿은 `Pacific Standard Time`을 쓰고 `Bias=480`, `DaylightBias=-60`, `ActiveTimeBias=420`을 저장하고 있었다. 12월 시험에서 관측한 편차(+16시간, −1시간)는 기존에 저장한 UTC−7 편향을 사용한 경우와 일치한다. 명시 시간대는 호스트와 게스트의 시간대 차이를 해소할 수 있고, DST 편향 전환과 실제 부팅 UTC는 게스트에서 확인해야 한다.
- Windows 로컬 RTC 이미지의 시간대가 확인되면 호스트 시간대와 독립적으로 IANA 시간대를 명시한다. `localtime`은 호스트와 이미지 RTC 시간대가 같은 경우에 사용한다. 이미지가 확인된 UTC RTC 모드일 때는 `utc`를 설정한다. 가져온 이미지의 RTC 정보가 미확인이면 운영자가 확인할 수 있도록 하고, Windows 내부 시각 검증에서 W32Time의 실행 여부와 실제 동기화 여부를 별도로 판정한다.
- 라이브 마이그레이션의 성공 기준은 이동 후 가동 상태와 시계 XML 보존, 게스트 내부 UTC·clocksource 확인이다. 시간 동기화 검증은 목적지에서 게스트가 정상 NTP 원본을 사용하고 수렴하는지 확인한다. Windows는 Stratum과 Leap Indicator를 함께 보고, 새 동기화를 검증하는 경우 `Last Successful Sync Time`의 갱신도 확인한다. [libvirt 마이그레이션](https://libvirt.org/migration.html) · [W32Time 진단](https://learn.microsoft.com/en-us/windows-server/networking/windows-time-service/windows-time-service-tools-and-settings)

## 라이브 마이그레이션 후 자동 수렴 시험

31·32번에서 Ubuntu, Rocky Linux, Windows를 실제 라이브 마이그레이션한 뒤 목적지에서 게스트 시스템 시각만 약 8초 늦췄다. 호스트 시각은 그대로 유지했고 목적지 NTP의 접근과 정상 상태를 확인했다. 오차 유도 이후 QGA 시간 설정, `chronyc makestep`, `w32tm /resync` 같은 수동 보정 없이 최대 150초 관측했다. 두 클러스터의 6개 시험 모두 목적지에서 실행을 계속했고 적용한 시계 XML을 유지했다.

| 게스트 | 31번 · 호스트 1 → 2 | 32번 · 호스트 2 → 3 |
| --- | --- | --- |
| Ubuntu 24.04 · systemd-timesyncd | 약 7.83초 → **0.12초**, 약 3초에 자동 동기화 확인 | 약 7.88초 → **0.17초**, 약 3초에 자동 동기화 확인 |
| Rocky Linux 9.5 · chrony | 관측 끝에도 약 **8.02초** 뒤처짐, 선택된 NTP 원본 없음 | 관측 끝에도 약 **8.05초** 뒤처짐, 선택된 NTP 원본 없음 |
| Windows Server 2022 · W32Time | 약 8.08초 → **0.14초**, 약 97초에 자동 동기화 확인(Stratum 3, Leap 0) | 약 8.12초 → **0.24초**까지 시각 회복. 마지막 성공 시각은 갱신됐으나 관측 종료에도 **Stratum 0, Leap 3**로 서비스 수렴 판정은 미충족 |

표의 편차는 게스트 시각과 목적지 호스트의 관측 시각을 비교한 값으로, 시리얼 전달과 수집 지연이 포함된다. Rocky 템플릿은 `makestep 1.0 3`을 사용했다. 이 정책의 초기 갱신 조건만으로 VM의 생명주기 전반에서 큰 오차가 즉시 정정된다고 가정하지 않는다. 32번 Windows 사례처럼 실제 시각과 서비스 동기화 상태가 다른 경우를 따로 기록한다. 위 값은 관측 창의 결과이며 그 이후 시간 서비스의 수렴은 미측정이다.

### 라이브 마이그레이션 후 시각 처리 설계

- 마이그레이션 성공과 시각 검증 결과를 각각 기록한다. 목적지에서 도메인이 실행 중이고 원본과 동일한 RTC·타이머 설정을 유지하는지 확인한 뒤, 호스트와 게스트의 UTC 편차를 읽는다. 목적지 호스트의 시간 원본이 정상일 때만 그 시각을 보정 기준으로 사용한다.
- 일반 운용에서 Ubuntu는 systemd-timesyncd, Rocky Linux는 chrony, Windows는 W32Time/AD의 정책을 따른다. 이들의 정상 여부는 설정된 NTP 원본이나 서비스 실행 여부만으로 판정하지 않는다. 최근 동기화 결과와 실제 UTC 편차를 함께 읽고 목표 범위(검증 기준 1초 이내)에 연속으로 들어올 때 복구 완료로 판단한다.
- 호스트 기준 보정을 명시적으로 사용하는 VM에 한해, 마이그레이션 후 허용 편차를 벗어나면 목적지 에이전트에서 QGA `guest-set-time`을 검토한다. 중복 이벤트는 같은 보정으로 처리하고, 게스트 시간 정책과 보정 방향을 확인한다. 명령 사용 가능 여부는 허용 목록, 실제 RPC 결과와 적용 후 재측정을 순서대로 확인한다. QGA 미연결·미지원·오류는 별도 진단 결과로 남긴다.
- 목적지 NTP 경로에 장애가 있는 경우 게스트 서비스의 자동 수렴 검증은 별도 상태로 표시한다. 재시험은 정상적인 NTP 왕복 통신과 목적지 호스트 시각 정상 상태에서 실시한다. [chrony](https://chrony-project.org/doc/4.6/chrony.conf.html#makestep) · [W32Time 조정 정책](https://learn.microsoft.com/en-us/windows-server/networking/windows-time-service/windows-time-service-tools-and-settings)

## 미수렴 원인 확인과 보정 재검증

### Rocky Linux · 테스트망 IPv4 소실

31·32번의 초기 Rocky 검증 복제 VM에서 `System ens2` DHCP 프로필이 다시 활성화됐다. DHCP를 제공하지 않는 격리망에서 45초 뒤 `ip-config-unavailable`과 `no lease`가 기록됐다. QGA 네트워크 조회에서도 NIC에 IPv4가 사라졌고, NTP 서버에 신규 요청이 들어오지 않았다. 앞선 시험의 Rocky 미수렴은 이 NTP 경로 불안정을 포함해 해석해야 한다.

복제 VM의 테스트 NIC를 NetworkManager와 cloud-init의 자동 네트워크 구성에서 제외하고 검증용 IPv4를 유지하도록 구성했다. 같은 Rocky 9.5 템플릿, 목적지 NTP, `utc + kvmclock present='yes'` 조건에서 다시 이동했다. 네트워크가 유지된 재시험에서는 chrony가 31번 약 **73.2초**, 32번 약 **73.4초**에 8초 편차를 자동 보정했다. 실제 게스트 로그에는 선택된 NTP 원본과 약 8초의 clock step이 기록됐다. 테스트 NIC의 구성은 격리 실험을 위한 조치다.

수동 시각 보정 재검증에서 초기 `chronyc online`, `makestep`, `burst` 호출은 해당 실행 환경에서 `501 Not authorised`로 거부됐다. 이 호출은 사용할 수 없는 제어 경로로 분류했다. 이어 다른 격리 복제 VM을 다시 이동시켜 약 8초 편차를 측정한 뒤 게스트 내부에서 `systemctl restart chronyd.service`를 적용했다. 검증된 NTP 원본과 기존 `iburst`·`makestep 1.0 3`을 유지한 상태에서 31번 **27.2초 후 0.23초**, 32번 **27.0초 후 0.04초**로 수렴했고 양쪽에서 `NTPSynchronized=yes`와 선택된 NTP 원본을 확인했다. 두 시험의 시계 XML도 이동 전후 같았다. [chronyc의 로컬 제어 권한과 시간 보정](https://chrony-project.org/doc/4.6/chronyc.html)

### Windows · 시각 보정 후 동기화 상태 전환

32번 Windows의 W32Time 디버그 로그에서 약 8초 시각 보정에 해당하는 `*SET*TIME*` 직후 `TimeSlip ... SetUnsync: LI:3 S:0`이 발생했다. 약 16초 뒤 새 유효 NTP 표본을 처리했고, 이어 다시 Stratum 4·Leap 0을 보고했다. 따라서 앞선 32번의 약 0.24초 편차와 미동기화 표시는 동시에 발생할 수 있다. 같은 조건의 재현에서 시간 서비스의 실제 자동 회복을 31번 **98.0초**, 32번 **94.4초**에 확인했다.

두 Windows 복제 VM을 다시 이동하고, 실제로 호스트보다 8초 이상 뒤처진 것이 관측된 뒤 `w32tm /resync /rediscover`를 한 번 적용했다. 양쪽 모두 명령은 종료 코드 0과 함께 `no time data was available`을 출력했다. 이후 목적지 NTP 요청·응답을 확인했고, 31번 **20.6초 후 0.22초**·Stratum 3·Leap 0, 32번 **20.4초 후 0.12초**·Stratum 4·Leap 0을 연속 관측했다. 서비스의 재탐색과 새 표본 획득, 실제 UTC 편차 및 동기화 상태를 함께 평가해야 한다. [W32Time 구성·진단](https://learn.microsoft.com/en-us/windows-server/networking/windows-time-service/windows-time-service-tools-and-settings)

### 설계 반영 사항

- 라이브 마이그레이션 후 목적지에서 VM 실행과 시계 XML을 확인한 뒤 게스트 IPv4, 승인된 NTP 원본에 대한 경로·응답, 게스트 UTC 편차, 시간 서비스 상태를 함께 확인한다. NTP 포트 또는 주소가 사라지면 먼저 연결을 복구하고 시각 문제와 구분한다.
- 시간 서비스가 보정하는 동안 W32Time의 Leap 3·Stratum 0 또는 chrony의 원본 미선택 상태를 별도 진단 결과로 기록한다. `Last Successful Sync Time` 또는 프로세스 종료 코드 하나만으로 성공을 판정할 수 없다. 실제 편차 1초 이내와 정상 시간 원본을 연속으로 관측해 완료를 판정한다.
- 승인된 원본의 재획득이 필요한 Windows에서는 게스트 내부 관리자 경로로 `w32tm /resync /rediscover`를 한 번 요청하고 실제 수신, 동기화 상태와 편차를 재확인한다. Rocky에서는 게스트 시간 서비스 정책이 초기 재획득 시 clock step을 허용하고 운영자가 승인한 경우에 `chronyd.service`의 재시작을 복구 수단으로 사용한다. `chronyc` 제어 권한이나 QGA 명령 지원 여부는 실제 호출 결과로 확인한다.
- 위 보정은 게스트 운영 절차의 검증이다. 향후 Mold 기능은 마이그레이션 성공을 유지한 채 시간 확인의 진행·완료·보정 불가 상태를 별도로 기록한다. 자동 호스트 기준 보정은 관리자가 선택한 VM에서 검증된 권한과 동기화된 목적지 시간을 바탕으로 실행한다.

## Rocky Linux 9.5 QGA 실패 경로 재현

실패한 32번 원본 VM의 실행 중 QGA는 `guest-set-time`을 `enabled=true`로 응답했다. RBD 루트 볼륨의 읽기 전용 스냅샷에서 `/etc/sysconfig/qemu-ga`의 `--allow-rpcs`에 `guest-set-time`이 포함되고, 활성 `--block-rpcs` 설정은 없음을 확인했다. `/sbin/hwclock`은 디스크에서 실행 권한이 있었고, 원본 QGA 바이너리도 이 경로를 사용했다. 실행 중 원본 QGA의 루트 사용자 조회는 `Input/output error`였고, 하이퍼바이저의 블록 장치 상태에는 오류가 표시되지 않았다.

원본의 루트 스냅샷을 사용한 격리 복제 VM에서 같은 QGA 9.0.0으로 다음 동작을 재현했다.

| 복제 VM의 조건 | `guest-info.enabled` | `guest-set-time` |
| --- | --- | --- |
| `hwclock` 실행 가능, 새 QGA | `true` | 성공 |
| `hwclock` 실행 권한 제거 후 QGA 재시작 | `true` | 원본과 동일한 `unsupported` |
| 실행 권한 복원, QGA 프로세스 유지 | `true` | `unsupported` 유지 |
| 실행 권한 복원 후 QGA 재시작 | `true` | 성공 |

명령 차단 가설은 원본의 허용 목록과 실행 중 응답을 근거로 배제했다. 같은 바이너리에서 `hwclock` 실행 가능 여부를 첫 호출 시 검사하고 프로세스에 캐시하는 실패 경로를 재현했다. 원본 디스크 파일이 현재 실행 가능한 것과 별개로, 원본의 실행 중 QGA가 처음 검사할 때 접근하지 못한 이유는 미확인이다. 원본의 파일 접근 오류와 QGA 로그를 점검하고, 게스트 운영자가 파일 접근을 복구한 뒤 필요 시 QGA를 재시작하도록 진단 절차에 기록한다. Mold는 `enabled=true` 외에도 호출 결과와 보정 후 편차를 확인하고, `unsupported`를 호스트의 타이머 설정 실패나 게스트 명령 차단과 구별해 보고한다. [QGA 9.0.0 실행 가능 여부 검사와 캐시](https://github.com/qemu/qemu/blob/v9.0.0/qga/commands-posix.c#L145-L162)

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

- 로컬 RTC 이미지에 시간대가 명시돼 있으면 그 IANA 시간대를 XML에 기록한다. 호스트와 이미지가 같은 시간대임을 확인했을 때 호스트 시간대 기준을 사용한다. UTC RTC 설정이 확인된 이미지에 UTC 기준을 적용한다. `Asia/Seoul`의 정상 동작 외에 호스트·게스트 시간대가 다른 경우와 DST 전환을 검증한다. 기존 가져오기 경로에서 원본 RTC 정보를 신뢰할 수 있는 경우의 상속 규칙을 먼저 확인한다.
- 기존 에이전트 옵션 `kvmclock.disable`을 정책에서 존중한다. 지원 여부는 libvirt·QEMU와 CPU 아키텍처에 맞춰 검증한다. `rtc`·`pit`·`hpet` 옵션은 재현 가능한 문제와 지원 버전 근거가 있는 경우에 추가한다.
- 새 정책 필드를 전달한다면 구버전 관리 서버와 에이전트 조합에서 누락된 필드를 처리하는 경로를 단위 테스트한다. 기존 VM의 전환 시점은 관리자가 선택하는 재정의 또는 중지 후 시작으로 설계하고, 라이브 마이그레이션에서는 전달받은 RTC 의미를 보존한다.

### 2. 시각 오차를 진단하고 검증된 보정 경로를 적용한다

- 32번의 실측 사례에서 Linux의 실제 clocksource, `chronyc tracking/sources` 또는 동등한 시간 동기화 상태, 기준 서버 도달성, 최근 VM 중단·마이그레이션 이력을 함께 확인한다. Windows는 `w32tm /query /status`와 `/source`로 AD 또는 NTP 원본을 확인한다.
- 정상 운용은 게스트 chrony/NTP와 W32Time/AD를 기준으로 검증한다. 라이브 마이그레이션, VM 일시정지/재개 또는 메모리 상태 복원 이후 장시간 차이가 재현되면, 호스트 시각을 신뢰하도록 명시적으로 설정한 VM을 대상으로 QEMU Guest Agent 보정을 적용한다.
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

## 구현과 배포 검증

관리 서버는 선택한 게스트 OS 카테고리를 우선 사용하고, 일반 카테고리에서는 확인 가능한 OS 표시명으로 Windows와 Linux를 분류한다. 관리 서버가 전달한 분류를 KVM 에이전트가 시계 XML에 적용한다. `Other Linux`도 지원하는 x86 KVM에서는 디스크 버스와 무관하게 `kvmclock`을 명시하고, 호스트의 `kvmclock.disable`을 적용한다. 정책 정보가 없는 이전 관리 서버와 미확인 게스트는 기존 호환 경로를 사용한다.

Windows 템플릿의 RTC 설정은 기존 템플릿 상세 정보에 `kvm.windows.rtc`로 기록한다. 템플릿 생성 시 `details[0].kvm.windows.rtc=America/Los_Angeles`와 같이 전달할 수 있다. 값이 `utc`면 UTC RTC, IANA 시간대면 해당 시간대의 로컬 RTC, `localtime`이거나 값이 없으면 호스트 시간대의 로컬 RTC를 생성한다. IANA 시간대가 확인된 이미지는 호스트 시간대에 의존하지 않도록 XML에 명시한다. 가져온 이미지의 RTC 값을 추정할 정보가 없으면 호환 기본값을 적용한다. 이 값은 VM 생성 화면에서 별도로 입력할 필요가 없다.

2026-12-08에 변경 클래스를 31·32번의 관리 서버 2대와 KVM 호스트 6대에 배포했다. 관리 서버의 `WEB-INF`와 `/client/` HTTP 200, 각 에이전트의 기존 실행 VM 유지, Mold API에서 전체 호스트 `Up`을 확인했다.

| Mold 라이브 마이그레이션 | Ubuntu 24.04 | Rocky Linux 9.5 | Windows Server 2022 |
| --- | --- | --- | --- |
| 31번 GFS2, 호스트 1 → 2 | 6.7초, `utc + kvmclock` | 6.6초, `utc + kvmclock` | 6.6초, `localtime + hypervclock` |
| 32번 RBD, 호스트 2 → 3 | 15.9초, `utc + kvmclock` | 13.0초, `utc + kvmclock` | 13.0초, `localtime + hypervclock` |

6대 모두 XML의 시계 속성 및 타이머가 이동 전후 동일했고 목적지에서 실행을 계속했다. Rocky의 이동 직후 QGA 실측 UTC 편차는 31번 약 0.022초, 32번 약 0.168초였다. 이 표는 Mold가 생성한 기본 XML과 실제 제품 마이그레이션 경로에 대한 결과다. 앞의 격리 실험은 게스트 시간 서비스의 강제 편차 복구를 검증했다. 32번에서는 Pacific 설정을 가진 검증용 Windows 템플릿을 별도로 만들고, VM 생성 시 `timezone='America/Los_Angeles' + hypervclock`이 자동으로 붙는 것을 확인했다. 같은 VM을 호스트 2에서 3으로 다시 이동했을 때도 해당 XML이 보존됐다. 이동 시간은 15.8초였다.

WSL ext4에서 API·서버·KVM 모듈과 기준 브랜치의 변경에 필요한 utils 의존 모듈을 빌드했다. 서버·KVM 시계 테스트 37개가 통과했다. 전체 KVM 테스트 클래스의 333개 중 실패한 PVLAN DHCP 삭제와 호스트 메모리 테스트 2개는 같은 환경의 변경 전 기준 커밋에서도 각각 재현했다.

Pacific Windows VM을 목적지에서 중지 후 다시 시작했을 때도 이미지 시간대와 `hypervclock`이 동일하게 생성됐다. 배포 후 31번 GFS2 Rocky VM에 QGA로 약 8초의 편차를 주는 추가 시험에서는 NTP 요청·응답을 관측했지만 150초 관측 창 내에 자동 수렴하지 않았다. 마지막 편차는 약 7.99초였으며 실험 종료 시 QGA로 다시 보정해 0.006초 이내를 확인했다. 32번의 배포 검증 Rocky에는 기본 시험망 IPv4가 없어서 강제 편차를 추가하지 않았다. 배포 검증에서 Ubuntu·Windows 게스트의 QGA는 미연결이었으며, 해당 OS들의 강제 편차 복구는 앞서 게스트 내부에서 실시한 격리 시험의 결과다. 운영 중 편차의 회복 속도는 게스트 시간 서비스에 의존한다.
