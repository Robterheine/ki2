package com.valterc.ki2.karoo.datatypes.text

import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.shifting.ShiftingGearingHelper
import java.util.Locale

class GearRatioDataType(extensionContext: Ki2ExtensionContext) :
    BaseGearingTextDataType(extensionContext, "DATATYPE_GEAR_RATIO") {

    override fun formatText(gearingHelper: ShiftingGearingHelper): String =
        String.format(Locale.US, "%.2f", gearingHelper.gearRatio)
}
