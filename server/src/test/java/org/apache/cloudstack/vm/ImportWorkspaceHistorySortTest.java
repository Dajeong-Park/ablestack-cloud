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

package org.apache.cloudstack.vm;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.apache.cloudstack.api.response.ImportVMTaskResponse;
import org.junit.Test;

import com.cloud.exception.InvalidParameterValueException;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ImportWorkspaceHistorySortTest {
    @Test
    public void usesNewestCreationByDefault() {
        assertEquals(" ORDER BY work.created DESC, work.uuid DESC", ImportWorkspaceHistory.Sort.parse(null, null).sqlOrder());
        assertEquals(" ORDER BY work.created ASC, work.uuid DESC", ImportWorkspaceHistory.Sort.parse("created", "asc").sqlOrder());
    }

    @Test(expected = InvalidParameterValueException.class)
    public void rejectsUnlistedSortKeys() {
        ImportWorkspaceHistory.Sort.parse("created, uuid", "asc");
    }

    @Test(expected = InvalidParameterValueException.class)
    public void rejectsUnknownSortDirection() {
        ImportWorkspaceHistory.Sort.parse("created", "newest");
    }

    @Test
    public void sortsProgressAsNumbersAndKeepsMissingValuesLast() throws Exception {
        ImportWorkspaceHistory.Row small = snapshot("small", "{\"syncdonebytes\":\"2\",\"synctotalbytes\":\"20\"}", null);
        ImportWorkspaceHistory.Row large = snapshot("large", null, "4.8 G / 5.0 G (96%)");
        ImportWorkspaceHistory.Row missing = snapshot("missing", null, null);
        List<ImportWorkspaceHistory.Row> rows = new ArrayList<>(List.of(large, missing, small));
        ImportWorkspaceHistory.Sort sort = ImportWorkspaceHistory.Sort.parse("progress", "asc");
        rows.sort(sort.snapshotOrder());
        assertEquals(List.of(small, large, missing), rows);
        rows.sort(ImportWorkspaceHistory.Sort.parse("progress", "desc").snapshotOrder());
        assertEquals(List.of(large, small, missing), rows);
        ImportVMTaskResponse shown = new ImportVMTaskResponse();
        small.applySnapshotSortValue(shown, sort);
        assertEquals(Integer.valueOf(10), shown.getSyncPercent());
    }

    @Test
    public void usesTheSameEffectiveStepForDisplayAndSort() throws Exception {
        ImportWorkspaceHistory.Row base = snapshot("base", "{\"displaystep\":\"Base Sync\"}", null);
        ImportWorkspaceHistory.Row done = snapshot("done", null, null);
        List<ImportWorkspaceHistory.Row> rows = new ArrayList<>(List.of(done, base));
        ImportWorkspaceHistory.Sort sort = ImportWorkspaceHistory.Sort.parse("step", "asc");
        rows.sort(sort.snapshotOrder());
        assertEquals(List.of(base, done), rows);
        ImportVMTaskResponse shown = new ImportVMTaskResponse();
        base.applySnapshotSortValue(shown, sort);
        assertEquals("Base Sync", shown.getDisplayStep());
    }

    private ImportWorkspaceHistory.Row snapshot(String id, String statusJson, String description) throws Exception {
        ImportWorkspaceHistory.Row row = new ImportWorkspaceHistory.Row(id, "vmware", id, null, null, null, null,
                "Completed", new Date(0), null, true);
        ResultSet records = mock(ResultSet.class);
        when(records.getString("snapshot_status_json")).thenReturn(statusJson);
        when(records.getString("snapshot_description")).thenReturn(description);
        if ("done".equals(id)) {
            when(records.getBoolean("snapshot_completed")).thenReturn(true);
        }
        row.readSortSnapshot(records);
        return row;
    }
}
