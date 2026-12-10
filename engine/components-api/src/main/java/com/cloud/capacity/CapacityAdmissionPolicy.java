// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.
package com.cloud.capacity;

import java.util.Locale;

import org.apache.cloudstack.framework.config.ConfigKey;

import com.cloud.exception.InvalidParameterValueException;
import com.cloud.hypervisor.Hypervisor.HypervisorType;
import com.cloud.storage.Storage.StoragePoolType;
import com.cloud.vm.VirtualMachine;

/** Shared policy vocabulary for deployment, allocation and configuration. */
public final class CapacityAdmissionPolicy {
    private static final String PREFIX = "capacity.admission.";
    private static final String[] MODES = {"allocated", "actual"};

    public static final ConfigKey<String> MODE = new ConfigKey<>(ConfigKey.CATEGORY_SYSTEM, String.class,
            PREFIX + "mode", Mode.ACTUAL.configValue(),
            "Use allocated capacity or measured physical usage for supported KVM VM and primary storage operations.",
            true, ConfigKey.Kind.Select, String.join(",", MODES));
    public static final ConfigKey<Double> HOST_CPU_LIMIT = fraction("host.cpu.disablethreshold", "0.85", ConfigKey.Scope.Global,
            "Maximum projected physical CPU usage on a host.");
    public static final ConfigKey<Double> HOST_MEMORY_LIMIT = fraction("host.memory.disablethreshold", "0.85", ConfigKey.Scope.Global,
            "Maximum projected physical memory usage on a host.");
    public static final ConfigKey<Double> CLUSTER_CPU_LIMIT = fraction("cluster.cpu.disablethreshold", "0.85", ConfigKey.Scope.Cluster,
            "Maximum projected physical CPU usage across eligible hosts in a cluster.");
    public static final ConfigKey<Double> CLUSTER_MEMORY_LIMIT = fraction("cluster.memory.disablethreshold", "0.85", ConfigKey.Scope.Cluster,
            "Maximum projected physical memory usage across eligible hosts in a cluster.");
    public static final ConfigKey<Double> CPU_NOTIFICATION_LIMIT = fraction("cpu.notificationthreshold", "0.75", ConfigKey.Scope.Cluster,
            "Physical CPU usage above which to notify in measured mode.");
    public static final ConfigKey<Double> MEMORY_NOTIFICATION_LIMIT = fraction("memory.notificationthreshold", "0.75", ConfigKey.Scope.Cluster,
            "Physical memory usage above which to notify in measured mode.");

    public enum Mode {
        ALLOCATED, ACTUAL;

        static Mode parse(String value) {
            if (MODES[0].equals(value)) {
                return ALLOCATED;
            }
            if (MODES[1].equals(value)) {
                return ACTUAL;
            }
            throw new InvalidParameterValueException("Capacity admission mode must be allocated or actual.");
        }

        public String configValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Operation {
        CREATE_STOPPED_VM,
        START_VM,
        CREATE_VOLUME,
        PREPARE_VOLUME,
        RESIZE_VOLUME,
        OTHER
    }

    public enum Reason {
        ALLOWED,
        UNSUPPORTED_RESOURCE,
        SAMPLE_MISSING,
        SAMPLE_STALE,
        CAPACITY_EXCEEDED,
        BACKEND_SPACE_UNAVAILABLE,
        RESERVATION_CONFLICT
    }

    private CapacityAdmissionPolicy() {
    }

    private static ConfigKey<Double> fraction(String name, String defaultValue, ConfigKey.Scope scope, String description) {
        return new ConfigKey<>(ConfigKey.CATEGORY_SYSTEM, Double.class, PREFIX + "actual." + name, defaultValue,
                description + " This is a fraction between 0 and 1.", true, scope);
    }

    public static boolean isSetting(String name) {
        return name != null && name.startsWith(PREFIX);
    }

    public static void validateSetting(String name, String value) {
        if (MODE.key().equals(name)) {
            Mode.parse(value);
            return;
        }
        if (!isSetting(name)) {
            return;
        }
        try {
            double fraction = Double.parseDouble(value);
            if (Double.isFinite(fraction) && fraction > 0 && fraction <= 1) {
                return;
            }
        } catch (NumberFormatException | NullPointerException ignored) {
            // Use the same error for missing and out-of-range values.
        }
        throw new InvalidParameterValueException(name + " must be greater than 0 and at most 1.");
    }

    /** Capture once at the start of an attempt. A new placement attempt may read the new mode. */
    public static Mode currentMode() {
        return Mode.parse(MODE.value());
    }

    public static boolean supportsCompute(Operation operation, VirtualMachine.Type vmType, HypervisorType hypervisor) {
        return operation == Operation.START_VM && vmType == VirtualMachine.Type.User && hypervisor == HypervisorType.KVM;
    }

    public static boolean supportsStorage(Operation operation, HypervisorType hypervisor, StoragePoolType type, boolean managed) {
        if (hypervisor != HypervisorType.KVM || managed || type == null || operation == Operation.OTHER) {
            return false;
        }
        return type == StoragePoolType.SharedMountPoint || type == StoragePoolType.Filesystem || type == StoragePoolType.RBD;
    }
}
