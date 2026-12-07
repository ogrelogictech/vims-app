package com.vims.app.report

import com.vims.app.data.CompanyProfile
import com.vims.app.data.WizardSelections

/** Text of the report email (Send report). */
object ReportEmail {
    /**
     * Greeting, report line, optional review link, signature, then the data v1.30 `reportDelivery.emailNotice`
     * (client Dec 7: who the report is for) after a blank line, so it sits just above the Drive link Gmail adds
     * when the PDF is too big to attach. A blank [notice] adds nothing.
     */
    fun body(s: WizardSelections, company: CompanyProfile, notice: String): String = buildString {
        append("Hi ${s.clientName.ifBlank { "there" }},\n\nAttached is your inspection report for ${s.fullAddress.ifBlank { s.street }}.")
        if (company.reviewUrl.isNotBlank()) append("\n\nIf you have a moment, we'd appreciate a review: ${company.reviewUrl}")
        append("\n\n${company.inspectorName.ifBlank { company.name }}\n${company.name}")
        if (notice.isNotBlank()) append("\n\n${notice.trim()}")
    }
}
