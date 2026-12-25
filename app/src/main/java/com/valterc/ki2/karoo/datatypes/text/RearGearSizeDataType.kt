package com.valterc.ki2.karoo.datatypes.text

import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.shifting.ShiftingGearingHelper

class RearGearSizeDataType(extensionContext: Ki2ExtensionContext) :
    BaseGearingTextDataType(extensionContext, "DATATYPE_REAR_GEAR_SIZE") {

    override fun formatText(gearingHelper: ShiftingGearingHelper): String =
        gearingHelper.rearGearTeethCount.toString()
}
