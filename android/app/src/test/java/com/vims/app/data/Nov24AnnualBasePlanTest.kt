package com.vims.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nov 24 (shared v1.27.1): the Play subscription's yearly base plan ID is "annual" (as set up in Play Console). */
class Nov24AnnualBasePlanTest {
    private val config = TestData.config

    // Shared v1.27.1 or later (Nov30RefinementsTest pins the current version).
    @Test fun data_version() = assertTrue(config.version, config.version.split(".").map { it.toInt() }.let { (a, b, c) -> a > 1 || (a == 1 && (b > 27 || (b == 27 && c >= 1))) })

    @Test fun playIds_matchPlayConsole() {
        val a = config.subscription.store.android
        assertEquals("vims_app", a.subscription)
        assertEquals("monthly", a.monthlyBasePlan)
        assertEquals("annual", a.yearlyBasePlan)
        assertEquals("vims_report_credit", a.reportCredit)
        // The built-in fallback matches, so a missing value can't bring "yearly" back.
        assertEquals("annual", AndroidStoreDef().yearlyBasePlan)
    }
}
