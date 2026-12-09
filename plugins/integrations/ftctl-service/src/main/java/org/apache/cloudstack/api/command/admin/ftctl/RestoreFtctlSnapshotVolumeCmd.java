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
package org.apache.cloudstack.api.command.admin.ftctl;

import com.cloud.event.EventTypes;
import com.cloud.ftctl.FtctlService;
import com.cloud.user.Account;
import com.cloud.uservm.UserVm;
import org.apache.cloudstack.acl.RoleType;
import org.apache.cloudstack.api.APICommand;
import org.apache.cloudstack.api.ApiCommandResourceType;
import org.apache.cloudstack.api.BaseAsyncCmd;
import org.apache.cloudstack.api.Parameter;
import org.apache.cloudstack.api.response.DiskOfferingResponse;
import org.apache.cloudstack.api.response.StoragePoolResponse;
import org.apache.cloudstack.api.response.UserVmResponse;
import org.apache.cloudstack.api.response.VolumeResponse;

import javax.inject.Inject;

@APICommand(name = RestoreFtctlSnapshotVolumeCmd.APINAME,
        description = "Restores a disk from a completed FT recovery snapshot as a new unattached volume",
        responseObject = VolumeResponse.class, authorized = {RoleType.Admin})
public class RestoreFtctlSnapshotVolumeCmd extends BaseAsyncCmd {
    public static final String APINAME = "restoreFtctlSnapshotVolume";

    @Inject
    private FtctlService ftctlService;

    @Parameter(name = "virtualmachineid", type = CommandType.UUID, entityType = UserVmResponse.class,
            required = true, description = "VM owning the FT recovery snapshot")
    private Long vmId;

    @Parameter(name = "snapshotid", type = CommandType.STRING, required = true, description = "FT recovery snapshot UUID")
    private String snapshotId;

    @Parameter(name = "diskvolumeid", type = CommandType.STRING, required = true, description = "original volume UUID in the FT recovery snapshot")
    private String diskVolumeId;

    @Parameter(name = "requestid", type = CommandType.STRING, required = true, description = "stable UUID for this restore request")
    private String requestId;

    @Parameter(name = "storageid", type = CommandType.UUID, entityType = StoragePoolResponse.class,
            required = true, description = "destination primary storage pool for the new volume")
    private Long storageId;

    @Parameter(name = "diskofferingid", type = CommandType.UUID, entityType = DiskOfferingResponse.class,
            required = true, description = "disk offering of the new volume")
    private Long diskOfferingId;

    @Parameter(name = "failbackcopy", type = CommandType.BOOLEAN, description = "restore from the failback retention archive")
    private Boolean failbackCopy;

    @Override
    public void execute() {
        VolumeResponse volume = ftctlService.restoreFtctlSnapshotVolume(vmId, snapshotId, diskVolumeId, requestId, storageId, diskOfferingId, Boolean.TRUE.equals(failbackCopy));
        volume.setResponseName(getCommandName());
        setResponseObject(volume);
    }

    @Override
    public long getEntityOwnerId() {
        UserVm vm = _entityMgr.findById(UserVm.class, vmId);
        return vm == null ? Account.ACCOUNT_ID_SYSTEM : vm.getAccountId();
    }

    @Override
    public String getEventType() {
        return EventTypes.EVENT_VOLUME_IMPORT;
    }

    @Override
    public String getEventDescription() {
        return "Restoring a new volume from FT recovery snapshot " + snapshotId;
    }

    @Override
    public ApiCommandResourceType getApiResourceType() {
        return ApiCommandResourceType.VirtualMachine;
    }

    @Override
    public Long getApiResourceId() {
        return vmId;
    }
}
