package com.valterc.ki2.karoo.datatypes.text

import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.shifting.ShiftingGearingHelper
import java.util.Locale

class GearsSizeDataType(extensionContext: Ki2ExtensionContext) :
    BaseGearingTextDataType(extensionContext, "DATATYPE_GEARS_SIZE") {

    override fun formatText(gearingHelper: ShiftingGearingHelper): String =
        String.format(Locale.US, "%02d-%02d", gearingHelper.frontGearTeethCount, gearingHelper.rearGearTeethCount)
}
