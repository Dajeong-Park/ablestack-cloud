// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// the License.  You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.

package org.apache.cloudstack.utils.linux;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.Scanner;

import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

public class CPUStat {
    protected Logger logger = LogManager.getLogger(getClass());

    private long[] previousAdmissionCpu;

    private Integer _cores;
    private UptimeStats _lastStats;
    private final String _sysfsCpuDir = "/sys/devices/system/cpu";
    private final String _uptimeFile = "/proc/uptime";
    private final String _loadavgFile = "/proc/loadavg";

    class UptimeStats {
        public Double upTime = 0d;
        public Double cpuIdleTime = 0d;

        public UptimeStats(Double upTime, Double cpuIdleTime) {
            this.upTime = upTime;
            this.cpuIdleTime = cpuIdleTime;
        }
    }

    public CPUStat () {
        init();
    }

    private void init() {
        _cores = getCoresFromLinux();
        _lastStats = getUptimeAndCpuIdleTime();
    }

    private UptimeStats getUptimeAndCpuIdleTime() {
        UptimeStats uptime = new UptimeStats(0d, 0d);
        File f = new File(_uptimeFile);
        try (Scanner scanner = new Scanner(f,"UTF-8");) {
            String[] stats = scanner.useDelimiter("\\Z").next().split("\\s+");
            uptime = new UptimeStats(Double.parseDouble(stats[0]), Double.parseDouble(stats[1]));
        } catch (FileNotFoundException ex) {
            logger.warn("File " + _uptimeFile + " not found:" + ex.toString());
        }
        return uptime;
    }

    private Integer getCoresFromLinux() {
        Integer cpus = 0;
        File cpuDir = new File(_sysfsCpuDir);
        File[] files = cpuDir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.getName().matches("cpu\\d+")) {
                    cpus++;
                }
            }
        }
        return cpus;
    }

    public Integer getCores() {
        return _cores;
    }

    public Double getCpuLoadAverage() {
        File f = new File(_loadavgFile);
        String[] load = {"0.0"};
        try (Scanner scanner = new Scanner(f,"UTF-8");) {
            load = scanner.useDelimiter("\\Z").next().split("\\s+");
        } catch (FileNotFoundException ex) {
            logger.warn("File " + _uptimeFile + " not found:" + ex.toString());
        }
        return Double.parseDouble(load[0]);
    }

    public synchronized double[] getAdmissionCpu() {
        try {
            List<String> lines = Files.readAllLines(Path.of("/proc/stat"));
            long[] current = parseAdmissionCpu(lines, System.nanoTime());
            long[] previous = previousAdmissionCpu;
            if (previous != null && current[3] - previous[3] < TimeUnit.SECONDS.toNanos(1)) {
                return null;
            }
            previousAdmissionCpu = current;
            return compareAdmissionCpu(previous, current);
        } catch (IOException | RuntimeException e) {
            previousAdmissionCpu = null;
            logger.debug("Cannot collect CPU counters for capacity admission.", e);
            return null;
        }
    }

    static long[] parseAdmissionCpu(List<String> lines, long time) {
        String[] ticks = lines.get(0).trim().split("\\s+");
        long total = 0;
        for (int i = 1; i <= 8; i++) {
            total = Math.addExact(total, Long.parseLong(ticks[i]));
        }
        long idle = Math.addExact(Long.parseLong(ticks[4]), Long.parseLong(ticks[5]));
        long online = lines.stream().filter(line -> line.matches("cpu[0-9]+\\s.*")).count();
        return new long[]{total, idle, online, time};
    }

    static double[] compareAdmissionCpu(long[] previous, long[] current) {
        if (previous == null || previous[2] != current[2] || current[2] == 0) {
            return null;
        }
        long elapsed = TimeUnit.NANOSECONDS.toMillis(current[3] - previous[3]);
        long total = current[0] - previous[0];
        long idle = current[1] - previous[1];
        if (elapsed <= 0 || total <= 0 || idle < 0 || idle > total) {
            return null;
        }
        return new double[]{((double) total - idle) / total, current[2], elapsed};
    }

    public Double getCpuUsedPercent() {
        Double cpuUsed = 0d;
        if (_cores == null || _cores == 0) {
            _cores = getCoresFromLinux();
        }

        UptimeStats currentStats = getUptimeAndCpuIdleTime();
        if (currentStats == null) {
            return cpuUsed;
        }

        Double timeElapsed = currentStats.upTime - _lastStats.upTime;
        Double cpuElapsed = (currentStats.cpuIdleTime - _lastStats.cpuIdleTime) / _cores;
        if (timeElapsed > 0) {
            cpuUsed = (1 - (cpuElapsed / timeElapsed)) * 100;
        }
        if (cpuUsed < 0) {
            cpuUsed = 0d;
        }
        _lastStats = currentStats;
        return cpuUsed;
    }
}
