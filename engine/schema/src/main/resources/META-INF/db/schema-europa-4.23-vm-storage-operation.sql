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
CREATE TABLE IF NOT EXISTS cloud.vm_storage_operation (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  uuid VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  vm_id BIGINT UNSIGNED NOT NULL,
  account_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  start_event_id BIGINT UNSIGNED NOT NULL,
  alert_id BIGINT UNSIGNED DEFAULT NULL,
  source_host_id BIGINT UNSIGNED DEFAULT NULL,
  kind VARCHAR(32) NOT NULL,
  phase VARCHAR(24) NOT NULL,
  batch_uuid VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  reason VARCHAR(64) DEFAULT NULL,
  progress_percent TINYINT UNSIGNED DEFAULT NULL,
  updated DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_vm_storage_operation_uuid (uuid),
  KEY idx_vm_storage_operation_event (start_event_id),
  KEY idx_vm_storage_operation_alert (alert_id),
  KEY idx_vm_storage_operation_owner_phase (account_id,phase,updated)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
