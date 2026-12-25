package com.valterc.ki2.activities.update;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.pm.ApplicationInfo;

import org.junit.jupiter.api.Test;

class UpdateStatusActivityTest {

    @Test
    void systemAppFlagsValidation_acceptsSystemAndUpdatedSystemOnly() {
        assertTrue(UpdateStatusActivity.isSystemAppFlags(ApplicationInfo.FLAG_SYSTEM));
        assertTrue(UpdateStatusActivity.isSystemAppFlags(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP));
        assertTrue(UpdateStatusActivity.isSystemAppFlags(ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_HAS_CODE));

        assertFalse(UpdateStatusActivity.isSystemAppFlags(0));
        assertFalse(UpdateStatusActivity.isSystemAppFlags(ApplicationInfo.FLAG_HAS_CODE));
    }
}
