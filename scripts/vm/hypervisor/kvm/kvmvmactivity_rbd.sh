#!/bin/bash
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.
help() {
   printf "Usage: $0
                    -p rbd pool name
                    -n pool auth username
                    -s pool auth secret
                    -h host
                    -i source host ip
                    -u volume uuid list
                    -t time on ms\n"
   exit 1
}
#set -x
PoolName=
PoolAuthUserName=
PoolAuthSecret=
HostIP=
SourceHostIP=
UUIDList=
interval=0
skeyPath="/var/lib/libvirt/images/"

while getopts 'p:n:s:h:i:u:t:' OPTION; do
   case $OPTION in
   p)
      PoolName="$OPTARG"
      ;;
   n)
      PoolAuthUserName="$OPTARG"
      ;;
   s)
      PoolAuthSecret="$OPTARG"
      ;;
   h)
      HostIP="$OPTARG"
      ;;
   i)
      SourceHostIP="$OPTARG"
      ;;
   u)
      UUIDList="$OPTARG"
      ;;
   t)
      interval="$OPTARG"
      ;;
   *)
      help
      ;;
   esac
done

if [ -z "$PoolName" ]; then
   exit 2
fi

# 1차 확인 : heartbeat 파일 체크
Timestamp=$(date +%s)
CurrentTime=$(date +"%Y-%m-%d %H:%M:%S")
getHbTime=$(
  timeout 10 rbd -p "$PoolName" \
      --id "${PoolAuthUserName}" \
      -m "${SourceHostIP}" \
      -K "${skeyPath}${PoolAuthSecret}" \
      image-meta get "MOLD-HB-${HostIP}" "${HostIP}" 2>/dev/null
)
hb_rc=$?
if [ $hb_rc -eq 0 ] && [[ $getHbTime =~ ^[0-9]+$ ]]; then
   diff=$(expr $Timestamp - $getHbTime)
   getHbTimeFmt=$(date -d @${getHbTime} '+%Y-%m-%d %H:%M:%S')
   logger -p user.info -t MOLD-HA-AC "[Checking] 호스트:$HostIP | HB 파일 체크(RBD, 스토리지:$PoolName) > [현 시간:$CurrentTime | HB 파일 시간:$getHbTimeFmt | 시간 차이:$diff초]"
   if [ "$diff" -lt 0 ]; then
      echo "### [HOST STATE : UNKNOWN] Heartbeat clock is ahead ###"
      exit 2
   fi
   if [ $diff -le $interval ]; then
      logger -p user.info -t MOLD-HA-AC "[Result]   호스트:$HostIP | HB 체크 결과(RBD, 스토리지:$PoolName) > [HOST STATE : ALIVE]"
      echo "### [HOST STATE : ALIVE] in [PoolType : RBD] ###"
      exit 0
   fi
else
   echo "### [HOST STATE : UNKNOWN] Heartbeat could not be read ###"
   exit 2
fi

if [ -z "$UUIDList" ]; then
   logger -p user.info -t MOLD-HA-AC "[Result]   호스트:$HostIP | HB 체크 결과(RBD, 스토리지:$PoolName) > [HOST HOST STATE : DEAD] 볼륨 UUID 목록이 비어 있음 => 호스트가 다운된 것으로 간주됨"
   echo " ### [HOST STATE : DEAD] Volume UUID list is empty => Considered host down in [PoolType : RBD] ###"
   exit 0
fi

collect_other_host_ips() {
   local ips=""
   local local_ips
   local_ips=$(ip -4 -o addr show 2>/dev/null | awk '{print $4}' | cut -d/ -f1 | grep -vxF "$HostIP" || true)
   ips="$local_ips"
   if [ -r /etc/hosts ]; then
      local target_num target_storage_ip peer_ips
      target_num=$(awk -v hip="$HostIP" '$1 == hip { for (i = 2; i <= NF; i++) if ($i ~ /^ablecube[0-9]*-[0-9]+$/) { sub(/.*-/, "", $i); print $i; exit } }' /etc/hosts)
      if [ -n "$target_num" ]; then
         target_storage_ip=$(awk -v name="pn-ablecube${target_num}" '{ for (i = 2; i <= NF; i++) if ($i == name) { print $1; exit } }' /etc/hosts)
         peer_ips=$(awk -v hip="$HostIP" -v sip="$target_storage_ip" '
            /^[[:space:]]*#/ || NF < 2 { next }
            {
               for (i = 2; i <= NF; i++) {
                  if ($i ~ /^(ablecube[0-9]*-[0-9]+|pn-ablecube[0-9]+)$/) {
                     if ($1 != hip && (sip == "" || $1 != sip)) {
                        print $1
                     }
                     break
                  }
               }
            }
         ' /etc/hosts)
         if [ -n "$peer_ips" ]; then
            ips="${ips}"$'\n'"${peer_ips}"
         fi
      fi
   fi
   printf '%s\n' "$ips" | awk 'NF && !seen[$0]++'
}

# 2차 확인 : RBD 이미지 사용 여부 체크
otherHostIps=$(collect_other_host_ips)
unknownActivity=false
libvirtPortChecked=false
libvirtPortOpen=false
for img in $(echo "$UUIDList" | tr ',' ' '); do
   if [ -z "$img" ] || [ "$img" = "null" ]; then
      continue
   fi
   # rbd status 명령어 실행 (5초 타임아웃 적용)
   output=$(timeout 5 rbd status "${PoolName}/${img}" \
      --id "${PoolAuthUserName}" \
      -m "${SourceHostIP}" \
      -K "${skeyPath}${PoolAuthSecret}" 2>&1)
   res=$?

   # 조회 오류는 UNKNOWN으로 남긴다. 성공한 Watchers: none만 비활동 증거다.
   if [ $res -ne 0 ]; then
      logger -p user.warn -t MOLD-HA-AC "[Checking] 호스트:${HostIP} | rbd status 명령어 실패 (${img}) : $output"
      unknownActivity=true
      continue
   fi

   if echo "$output" | grep -q '^ *Watchers: none'; then
      continue
   fi

   if ! echo "$output" | grep -q '^[[:space:]]*watcher='; then
      unknownActivity=true
      continue
   fi

   watcherIps=$(echo "$output" | sed -nE 's/^[[:space:]]*watcher=(\[[^]]+\]|[^:[:space:]]+):.*/\1/p' | tr -d '[]')
   if [ -z "$watcherIps" ]; then
      unknownActivity=true
      continue
   fi
   targetWatcherFound=false
   ignoredWatchers=""
   while IFS= read -r wip; do
      [ -z "$wip" ] && continue
      if [ -n "$otherHostIps" ] && printf '%s\n' "$otherHostIps" | grep -Fxq "$wip"; then
         ignoredWatchers="${ignoredWatchers:+${ignoredWatchers},}${wip}"
         continue
      fi
      targetWatcherFound=true
      break
   done <<< "$watcherIps"
   if [ "$targetWatcherFound" = false ]; then
      logger -p user.info -t MOLD-HA-AC "[Checking] 호스트:${HostIP} | ${img} 타 호스트 Watcher(${ignoredWatchers})만 존재 -> 대상 호스트 비활동으로 간주"
      continue
   fi

   # Watcher가 있어도 포트 응답만으로 호스트 정지를 증명할 수 없다.
   # Libvirt 포트 조회 실패는 UNKNOWN이며 DEAD로 집계하지 않는다.
   if [ "$libvirtPortChecked" = false ]; then
      libvirtPortChecked=true
      if timeout 1 bash -c "</dev/tcp/$HostIP/16509" >/dev/null 2>&1 || timeout 1 bash -c "</dev/tcp/$HostIP/16514" >/dev/null 2>&1; then
         libvirtPortOpen=true
      fi
   fi
   if [ "$libvirtPortOpen" = false ]; then
      logger -p user.warn -t MOLD-HA-AC "[Checking] 호스트:${HostIP} | ${img} Watcher 존재, Libvirt 포트(16509/16514) 응답 없음 -> 활동 상태 UNKNOWN"
      unknownActivity=true
      continue
   fi

   # rbd status 성공 + Watcher 존재 + Libvirt 포트 응답 => ALIVE
   logger -p user.info -t MOLD-HA-AC "[Result]   호스트:${HostIP} | AC 체크 결과(RBD, 스토리지:$PoolName) > [HOST STATE : ALIVE] ${img} 볼륨에 Watcher 모니터 존재 및 네트워크 응답 확인"
   echo "### [HOST STATE : ALIVE] in [PoolType : RBD] ###"
   exit 0
done
if [ "$unknownActivity" = true ]; then
   echo "### [HOST STATE : UNKNOWN] Unable to verify all volume watchers or remote activity ###"
   exit 2
fi
# Every volume was successfully observed without watchers.
logger -p user.info -t MOLD-HA-AC "[Result]   호스트:${HostIP} | HB 체크 결과(RBD, 스토리지:$PoolName) > [HOST STATE : DEAD] 볼륨 이미지 목록의 정상 동작을 확인할 수 없음 => 호스트가 다운된 것으로 간주됨"
echo "### [HOST STATE : DEAD] Unable to confirm normal activity of volume image list => Considered host down in [PoolType : RBD] ###"
exit 0
