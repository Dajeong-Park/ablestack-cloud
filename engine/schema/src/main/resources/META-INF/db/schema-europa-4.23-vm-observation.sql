-- Licensed to the Apache Software Foundation (ASF) under one
-- or more contributor license agreements.  See the NOTICE file
-- distributed with this work for additional information
-- regarding copyright ownership.  The ASF licenses this file
-- to you under the Apache License, Version 2.0 (the
-- "License"); you may not use this file except in compliance
-- with the License.  You may obtain a copy of the License at
--
--   http://www.apache.org/licenses/LICENSE-2.0
--
-- Unless required by applicable law or agreed to in writing,
-- software distributed under the License is distributed on an
-- "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
-- KIND, either express or implied.  See the License for the
-- specific language governing permissions and limitations
-- under the License.
-- System-managed current user VM observation. No API-mutated metadata or raw event log.
CREATE TABLE IF NOT EXISTS `cloud`.`vm_observation_current` (
    `vm_id` bigint unsigned NOT NULL,
    `host_id` bigint unsigned NOT NULL,
    `account_id` bigint unsigned NOT NULL,
    `placement_revision` bigint unsigned NOT NULL,
    `boot_id` char(36) NOT NULL,
    `generation_hash` char(64) NOT NULL,
    `source_epoch` char(36) NOT NULL,
    `last_seq` bigint unsigned NOT NULL,
    `last_event_id` varchar(128) NOT NULL,
    `incident_ref` varchar(40) DEFAULT NULL,
    `decision` varchar(32) NOT NULL,
    `availability` varchar(24) NOT NULL,
    `observed_at` datetime(3) NOT NULL,
    `received_at` datetime(3) NOT NULL,
    `age_at_receive_ms` bigint unsigned NOT NULL,
    `payload_json` text NOT NULL,
    PRIMARY KEY (`vm_id`),
    KEY `i_vm_observation_host_age` (`host_id`, `availability`, `received_at`),
    CONSTRAINT `fk_vm_observation_current_vm` FOREIGN KEY (`vm_id`) REFERENCES `vm_instance` (`id`) ON DELETE CASCADE,
    CONSTRAINT `ck_vm_observation_payload` CHECK (OCTET_LENGTH(`payload_json`) <= 8192)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
