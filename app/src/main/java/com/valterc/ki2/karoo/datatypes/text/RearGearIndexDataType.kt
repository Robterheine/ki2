package com.valterc.ki2.karoo.datatypes.text

import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.shifting.ShiftingGearingHelper

class RearGearIndexDataType(extensionContext: Ki2ExtensionContext) :
    BaseGearingTextDataType(extensionContext, "DATATYPE_REAR_GEAR_INDEX") {

    override fun formatText(gearingHelper: ShiftingGearingHelper): String =
        gearingHelper.rearGear.toString()
}
