package com.vims.app.data

import com.vims.app.report.ReportEmail
import com.vims.app.report.ReportPhotoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Client Dec 7 (shared v1.30.0 / v1.30.1 `reportDelivery`): full-quality report photos again, and a notice under the report email's signature. */
class Dec7ReportDeliveryTest {
    private val config = TestData.config
    private val notice = "This inspection report is for the home buyers and their real estate agent only (In NH the buyer only). " +
        "It should not be distributed beyond those parties without written consent."

    @Test fun data_version() = assertEquals("1.30.1", config.version)

    @Test fun reportPhotos_fullQuality() {
        assertEquals("full", config.reportDelivery.photos)
        assertTrue(config.reportDelivery.fullQualityPhotos)
        // What ReportPdfGenerator uses when no quality is passed in.
        assertTrue(ReportPhotoQuality(full = config.reportDelivery.fullQualityPhotos).full)
        // Missing key or any other value = the 0.41.2 JPEG photos.
        assertFalse(ReportDeliveryDef().fullQualityPhotos)
        assertFalse(ReportDeliveryDef(photos = "compressed").fullQualityPhotos)
    }

    @Test fun emailNotice_afterSignature() {
        assertEquals(notice, config.reportDelivery.emailNotice)
        val s = WizardSelections(fields = mapOf(WizardSelections.F_CLIENT to "Pat Doe", WizardSelections.F_ADDRESS to "12 Elm St, Provo, UT 84601"))
        val company = CompanyProfile(name = "Vision Property Inspections", inspectorName = "Jeremy Heath")
        val body = ReportEmail.body(s, company, config.reportDelivery.emailNotice)
        assertTrue(body.startsWith("Hi Pat Doe,\n\nAttached is your inspection report for "))
        assertTrue(body, body.endsWith("Jeremy Heath\nVision Property Inspections\n\n$notice"))
        // Blank notice = the body as before.
        assertTrue(ReportEmail.body(s, company, " ").endsWith("Jeremy Heath\nVision Property Inspections"))
    }
}
