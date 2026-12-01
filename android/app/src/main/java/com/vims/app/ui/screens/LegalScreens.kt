package com.vims.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.em
import com.vims.app.data.AgreementBoxes
import com.vims.app.data.AgreementPiece
import com.vims.app.data.AgreementText
import com.vims.app.data.AgreementBlocks
import com.vims.app.data.AgreementDocBlock
import com.vims.app.data.AgreementEditBlock
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateListOf
import com.vims.app.ui.back
import com.vims.app.ui.components.BtnRow
import com.vims.app.ui.components.ChooserRow
import com.vims.app.ui.components.ConfirmDialog
import com.vims.app.ui.components.HdrAction
import com.vims.app.ui.components.Hint
import com.vims.app.util.Filters
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.core.content.FileProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.vims.app.data.Eula
import com.vims.app.ui.AppViewModel
import com.vims.app.ui.components.BtnKind
import com.vims.app.ui.components.FieldError
import com.vims.app.ui.components.TopStrip
import com.vims.app.ui.components.VBtn
import com.vims.app.ui.components.VInput
import com.vims.app.ui.components.VScreen
import com.vims.app.ui.components.vCard
import com.vims.app.ui.theme.T
import com.vims.app.ui.theme.V
import com.vims.app.ui.theme.VIcons

/** The EULA rendered verbatim from eula.json: title, revised date, intro, numbered section headings, paragraphs, footer. */
@Composable
fun EulaBody(eula: Eula, error: String? = null) {
    if (!eula.isValid) {
        // Never a blank card: say what happened (details are also in logcat under VIMS-EULA).
        Column(Modifier.fillMaxWidth().vCard(border = V.c1).padding(16.dp)) {
            Text("The license agreement couldn't be loaded", style = T.ui(14.sp, FontWeight.Bold, V.c1))
            Text("Please reinstall or update VIMS. If this keeps happening, contact support.", style = T.ui(13.sp, color = V.ink2, lineHeight = 19.sp), modifier = Modifier.padding(top = 6.dp))
            if (error != null) Text(error, style = T.mono(11.sp, color = V.ink3), modifier = Modifier.padding(top = 8.dp))
        }
        return
    }
    Column(Modifier.fillMaxWidth().vCard().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
        Text(eula.title, style = T.display(17.sp, FontWeight.ExtraBold, lineHeight = 21.sp), modifier = Modifier.padding(bottom = 4.dp))
        Text("Revised ${eula.revised}", style = T.ui(12.sp, color = V.ink3), modifier = Modifier.padding(bottom = 12.dp))
        eula.intro.forEach { EulaPara(it) }
        eula.sections.forEach { s ->
            Text(s.heading, style = T.display(14.sp, FontWeight.Bold, V.brandDeep), modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            s.paragraphs.forEach { EulaPara(it) }
        }
        if (eula.footer.isNotBlank()) Text(eula.footer, style = T.ui(11.5.sp, color = V.ink3, lineHeight = 16.sp), modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
    }
}

@Composable
private fun EulaPara(t: String) { Text(t, style = T.ui(13.sp, color = V.ink2, lineHeight = 20.sp), modifier = Modifier.padding(bottom = 10.dp)) }

/** Settings → Legal → End User License Agreement (also opened from the sign-up checkbox link). */
@Composable
fun EulaScreen(vm: AppViewModel, nav: NavHostController) {
    VScreen("License agreement", companyName(vm), net(vm), backAction(nav)) { EulaBody(vm.eula, vm.eulaError) }
}

/** "I have read and agree to the VIMS End User License Agreement…" — the agreement name opens the viewer. */
@Composable
fun EulaCheckbox(checked: Boolean, onChange: (Boolean) -> Unit, error: String?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Checkbox) { onChange(!checked) },
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val shape = RoundedCornerShape(5.dp)
            Box(
                Modifier.padding(top = 1.dp).size(22.dp).clip(shape).background(if (checked) V.brand else V.paper)
                    .border(if (error != null) 1.5.dp else 1.5.dp, if (error != null) V.c1 else if (checked) V.brand else V.ink3, shape),
                contentAlignment = Alignment.Center,
            ) { if (checked) Icon(VIcons.checkBold, null, tint = Color.White, modifier = Modifier.size(15.dp)) }
            Text(buildAnnotatedString {
                append("I have read and agree to the ")
                withLink(LinkAnnotation.Clickable("eula", TextLinkStyles(SpanStyle(color = V.brand, fontWeight = FontWeight.SemiBold))) { onOpen() }) {
                    append("VIMS End User License Agreement")
                }
                append(", which governs the free trial and subscription.")
            }, style = T.ui(13.5.sp, color = V.ink2, lineHeight = 19.5.sp))
        }
        FieldError(error)
    }
}

/** Full-screen gate when eula.json's version differs from what the signed-in user accepted. */
@Composable
fun EulaReacceptGate(vm: AppViewModel, onSignOut: () -> Unit) {
    BackHandler {} // must accept or sign out
    Column(Modifier.fillMaxSize().background(V.paper2)) {
        Column(Modifier.fillMaxWidth().background(V.hdr).statusBarsPadding()) {
            TopStrip(net(vm))
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp)) {
                Text("Updated license agreement", style = T.display(17.sp, FontWeight.Bold, Color.White))
                Text("Please review and accept to continue", style = T.ui(12.sp, color = V.hdrSub))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("The VIMS End User License Agreement has been revised (${vm.eula.revised}). Read it below and tap I agree to keep using VIMS.",
                style = T.ui(13.sp, color = V.ink3, lineHeight = 19.sp), modifier = Modifier.padding(bottom = 12.dp))
            EulaBody(vm.eula, vm.eulaError)
        }
        GateButtons(vm, onSignOut)
    }
}

@Composable
private fun ColumnScope.GateButtons(vm: AppViewModel, onSignOut: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(V.paper).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
        VBtn("I agree", { vm.acceptEula() }, icon = VIcons.check)
        VBtn("Sign out", onSignOut, Modifier.padding(top = 10.dp), BtnKind.Ghost, icon = VIcons.signOut)
    }
}

/* ------------------------------------------------------------------ inspection agreement */

/**
 * "Inspection agreement" viewer. VIMS default agreement (inspection-agreement.json): title, header form lines in a boxed
 * mono block, body paragraphs / bullets, state disclosures (all states when [state] is blank — Company profile; only that
 * state's entry from the wizard), then the closing. A company's edited version is shown whole instead (it can't be
 * filtered by state; the locked form block stays boxed after its title), under a short note. If the company uses its own uploaded agreement, a note at the top says the VIMS
 * text is shown for reference and offers to open their file. The top bar's Download prints what's shown to a PDF
 * (Share / Save to device) — every user can download.
 */
@Composable
fun AgreementScreen(vm: AppViewModel, nav: NavHostController, routeState: String, inspId: String? = null, fromWizard: Boolean = false) {
    val company by vm.company.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val a = vm.agreement
    val edited = company.editedAgreement
    // Data v1.15 agreementPrefill: from an inspection (inspection screen) or the wizard (step 4 button) the agreement is filled
    // in from those values and ends with "Email inspection agreement". Settings / Company profile: blank, no button.
    val inspections by vm.inspections.collectAsState()
    val wizardSel = vm.wizard.collectAsState().value.sel
    val fillSel = when {
        inspId != null -> inspections[inspId]?.inspection?.selections
        fromWizard -> wizardSel
        else -> null
    }
    val fill = remember(fillSel, company.name) { fillSel?.let { vm.agreementFillInput(it) } }
    val state = fillSel?.state?.takeIf { it.isNotBlank() } ?: routeState
    var sending by remember { mutableStateOf(false) }
    val sub = if (state.isBlank()) "All 50 states" else vm.config.stateName(state)
    var pdf by remember { mutableStateOf<AppViewModel.AgreementPdfFile?>(null) }
    var sheet by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = pdf?.file
        if (uri != null && f != null) vm.saveAgreementPdf(f, uri)
    }
    val download = HdrAction(VIcons.download, "Download PDF") {
        if (!busy) {
            busy = true
            scope.launch {
                val r = vm.buildAgreementPdf(state, fill)
                busy = false
                if (r == null) vm.toast("Could not create the PDF") else { pdf = r; sheet = true }
            }
        }
    }
    val canDownload = edited != null || a.isValid
    pdf?.takeIf { sheet }?.let { f ->
        Dialog(onDismissRequest = { sheet = false }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(V.paper).padding(vertical = 14.dp)) {
                Text("Download agreement", style = T.display(17.sp, FontWeight.Bold), modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 2.dp))
                Text("${f.file.name} · ${f.pages} page${if (f.pages == 1) "" else "s"}", style = T.ui(12.5.sp, color = V.ink3, lineHeight = 17.sp),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
                ChooserRow(VIcons.share, "Share PDF") { sheet = false; shareAgreementPdf(ctx, vm, f.file) }
                ChooserRow(VIcons.download, "Save to device") { sheet = false; saveAs.launch(f.file.name) }
                ChooserRow(null, "Cancel", V.ink3) { sheet = false }
            }
        }
    }
    VScreen("Inspection agreement", sub, net(vm), backAction(nav), if (canDownload) listOf(download) else emptyList()) {
        val ownName = company.uploadedAgreement
        if (ownName != null) {
            AccentCard(V.signal, Modifier.padding(bottom = 12.dp)) {
                Text(buildAnnotatedString {
                    append("Your company uses its own agreement (")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(ownName) }
                    append("). Below is the VIMS agreement for reference.")
                }, style = T.ui(13.sp, color = V.signalInk, lineHeight = 19.sp))
                Row(
                    Modifier.padding(top = 6.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { openOwnAgreement(ctx, vm) }.padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(VIcons.preview, null, tint = V.brand, modifier = Modifier.size(16.dp))
                    Text("Open your agreement", style = T.ui(13.sp, FontWeight.SemiBold, V.brand))
                }
            }
        }
        if (edited != null) {
            AccentCard(V.brand, Modifier.padding(bottom = 12.dp)) {
                Text("Your company's edited version of the VIMS agreement.", style = T.ui(13.sp, color = V.ink2, lineHeight = 19.sp))
            }
        } else if (!a.isValid) {
            Column(Modifier.fillMaxWidth().vCard(border = V.c1).padding(16.dp)) {
                Text("The inspection agreement couldn't be loaded", style = T.ui(14.sp, FontWeight.Bold, V.c1))
                Text("Please reinstall or update VIMS. If this keeps happening, contact support.", style = T.ui(13.sp, color = V.ink2, lineHeight = 19.sp), modifier = Modifier.padding(top = 6.dp))
                vm.agreementError?.let { Text(it, style = T.mono(11.sp, color = V.ink3), modifier = Modifier.padding(top = 8.dp)) }
            }
            return@VScreen
        }
        val pieces = remember(company, state, fill) { vm.agreementPieces(company, state, fill) }
        Column(Modifier.fillMaxWidth().vCard().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            pieces.forEach { AgreementPieceView(it) }
        }
        if (fill != null) {
            if (ownName != null) Text("Your own agreement is attached as uploaded. It can't be filled in automatically.",
                style = T.ui(12.5.sp, color = V.ink3, lineHeight = 17.sp), modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 14.dp))
            VBtn(vm.config.agreementPrefill.emailButton.label.ifBlank { "Email inspection agreement" }, {
                if (!sending) {
                    sending = true
                    scope.launch { emailAgreement(ctx, vm, fill, state); sending = false }
                }
            }, Modifier.padding(top = if (ownName != null) 10.dp else 16.dp), icon = VIcons.mail, enabled = !sending)
        }
    }
}

/**
 * Data v1.15 "Email inspection agreement": the filled-in agreement PDF (or the company's own uploaded agreement, unchanged)
 * plus the state's required documents (stateRules[state].docs), in the mail composer — To = client email (empty when none),
 * no CC, subject / body per agreementPrefill.emailButton. ACTION_SEND_MULTIPLE straight to the email app (a chooser of email
 * apps when there are several); with no email app on the device, the plain share sheet with the same attachments. Nothing is
 * stored, no toast (the composer is the feedback).
 */
suspend fun emailAgreement(ctx: Context, vm: AppViewModel, fill: com.vims.app.data.AgreementFillInput, state: String) {
    val c = vm.company.value
    val own = c.uploadedAgreement != null
    val main = if (own) vm.ownAgreementAttachment() else vm.buildAgreementPdf(state, fill)?.file
    if (main == null) { vm.toast(if (own) "Your agreement file isn't on this device" else "Could not create the PDF"); return }
    val docs = vm.config.stateRule(state)?.docs.orEmpty()
    val docFiles = docs.mapNotNull { d -> stateDocFile(ctx, d.file)?.let { d to it } }
    val files = listOf(main) + docFiles.map { it.second }
    val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", it) })
    val mimes = files.map { agreementMime(it.extension) }.distinct()
    val body = com.vims.app.data.AgreementFill.body(fill, c.name, com.vims.app.util.displayPhone(c.phone), docFiles.map { it.first.name }, vm.config.stateName(state))
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = mimes.singleOrNull() ?: "*/*"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        if (fill.clientEmail.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(fill.clientEmail.trim()))
        putExtra(Intent.EXTRA_SUBJECT, com.vims.app.data.AgreementFill.subject(fill.street))
        putExtra(Intent.EXTRA_TEXT, body)
        clipData = android.content.ClipData.newRawUri(files[0].name, uris[0]).also { cd -> uris.drop(1).forEach { cd.addItem(android.content.ClipData.Item(it)) } }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    // Mail composer: the email apps (apps that handle mailto:) that take these attachments. One → it opens straight away;
    // several → a chooser of just those; none (no mail app / account) → the share sheet with the same attachments, as the
    // report email does. (A mailto: selector can't be used: the chooser then finds no target for SEND_MULTIPLE.)
    val pm = ctx.packageManager
    val mailPkgs = pm.queryIntentActivities(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:")), 0).map { it.activityInfo.packageName }.toSet()
    val targets = pm.queryIntentActivities(send, 0)
    val mailTargets = targets.filter { it.activityInfo.packageName in mailPkgs }
    if (com.vims.app.BuildConfig.DEBUG) android.util.Log.d("VIMS-Share", "ACTION_SEND_MULTIPLE agreement mailApps=${mailTargets.map { it.activityInfo.packageName }} type=${send.type} to=${send.getStringArrayExtra(Intent.EXTRA_EMAIL)?.toList()} " +
        "cc=${send.getStringArrayExtra(Intent.EXTRA_CC)?.toList()} subject=${send.getStringExtra(Intent.EXTRA_SUBJECT)} files=${files.map { "${it.name}(${it.length()})" }}\n$body")
    try {
        when {
            mailTargets.size == 1 -> ctx.startActivity(Intent(send).setClassName(mailTargets[0].activityInfo.packageName, mailTargets[0].activityInfo.name))
            mailTargets.size > 1 -> ctx.startActivity(Intent.createChooser(send, "Email inspection agreement").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                targets.filter { it !in mailTargets }.map { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }.toTypedArray()))
            else -> ctx.startActivity(Intent.createChooser(send, "Send inspection agreement"))
        }
    } catch (_: ActivityNotFoundException) {
        vm.toast("No app available to send the agreement")
    }
}

/** One [AgreementPiece] as the viewer shows it ([com.vims.app.report.AgreementPdf] prints the same list). */
@Composable
private fun AgreementPieceView(p: AgreementPiece) {
    when (p) {
        is AgreementPiece.Title -> BoxedText(filledText(p.text), T.display(18.sp, FontWeight.ExtraBold, lineHeight = 22.sp), Modifier.padding(bottom = 10.dp))
        is AgreementPiece.Form -> BoxedText(filledText(p.lines, p.bold), T.mono(11.5.sp, color = V.ink2).copy(lineHeight = 20.sp),
            Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(9.dp)).background(V.paper2)
                .border(1.dp, V.line, RoundedCornerShape(9.dp)).padding(horizontal = 12.dp, vertical = 10.dp))
        is AgreementPiece.Para -> BoxedText(filledText(listOf(p.text), mapOf(0 to p.bold)),
            T.ui(13.sp, if (p.lead) FontWeight.SemiBold else FontWeight.Normal, if (p.lead) V.ink else if (p.muted) V.ink3 else V.ink2, lineHeight = 20.sp), Modifier.padding(bottom = 9.dp))
        is AgreementPiece.Bullet -> Row(Modifier.padding(start = 4.dp, bottom = 9.dp)) {
            Text("•", style = T.ui(13.sp, color = V.ink2, lineHeight = 20.sp), modifier = Modifier.width(12.dp))
            BoxedText(filledText(p.text), T.ui(13.sp, color = V.ink2, lineHeight = 20.sp), Modifier.weight(1f))
        }
        is AgreementPiece.Heading -> BoxedText(filledText(p.text), T.display(14.sp, FontWeight.Bold, V.brandDeep), Modifier.padding(top = 14.dp, bottom = 8.dp))
        is AgreementPiece.Disclosure -> BoxedText(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = V.ink)) { append("${p.state}:") }
            append(" "); append(filledText(p.text))
        }, T.ui(13.sp, color = V.ink2, lineHeight = 20.sp), Modifier.padding(bottom = 9.dp))
        is AgreementPiece.Note -> Text(p.text, style = T.ui(11.5.sp, color = V.ink3, lineHeight = 16.sp), modifier = Modifier.padding(bottom = 9.dp))
    }
}

private const val BOX_EMPTY = "box-empty"
private const val BOX_TICKED = "box-ticked"

/**
 * Client Nov 4 (`agreementPrefill.checkboxes._boxDrawing`): the agreement's ☐ / ☒ as shapes. Compose never shapes the marker's
 * text, [filledText] gives it an [InlineTextContent] placeholder, and the alternate text is only read out by TalkBack.
 */
private val agreementBoxes: Map<String, InlineTextContent> = listOf(BOX_EMPTY to false, BOX_TICKED to true).associate { (id, ticked) ->
    id to InlineTextContent(Placeholder(1.32.em, 1.2.em, PlaceholderVerticalAlign.TextCenter)) { AgreementBoxShape(ticked) }
}

/** Empty: an outlined square. Ticked: a solid square with a white X, obvious at a glance. */
@Composable
private fun AgreementBoxShape(ticked: Boolean) {
    val outline = V.ink2
    val fill = V.brand
    Canvas(Modifier.fillMaxSize()) {
        val side = minOf(size.width, size.height) * .9f
        val tl = Offset((size.width - side) / 2f, (size.height - side) / 2f)
        val box = Size(side, side)
        if (ticked) {
            drawRect(fill, tl, box)
            val i = side * .24f
            val w = side * .17f
            drawLine(Color.White, tl + Offset(i, i), tl + Offset(side - i, side - i), w, StrokeCap.Round)
            drawLine(Color.White, tl + Offset(side - i, i), tl + Offset(i, side - i), w, StrokeCap.Round)
        } else {
            drawRect(outline, tl, box, style = Stroke(1.dp.toPx().coerceAtLeast(side * .09f)))
        }
    }
}

/** [Text] that draws the agreement's boxes; build [text] with [filledText]. */
@Composable
private fun BoxedText(text: AnnotatedString, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    Text(text, style = style, modifier = modifier, inlineContent = agreementBoxes)
}

private fun filledText(text: String) = filledText(listOf(text), emptyMap())

/**
 * Lines joined with line breaks; the values filled in from the inspection (data v1.15) in bold, darker ink; each ☐ / ☒ an inline
 * placeholder (see [agreementBoxes]), so those characters never reach the text layout.
 */
private fun filledText(lines: List<String>, bold: Map<Int, List<IntRange>>) = buildAnnotatedString {
    val boldStyle = SpanStyle(fontWeight = FontWeight.Bold, color = V.ink)
    lines.forEachIndexed { k, raw ->
        if (k > 0) append("\n")
        val line = AgreementBoxes.glued(raw)
        val ranges = bold[k].orEmpty().filter { it.first >= 0 && it.last < line.length }
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (AgreementBoxes.isBox(c)) {
                appendInlineContent(if (AgreementBoxes.isTicked(c)) BOX_TICKED else BOX_EMPTY, if (AgreementBoxes.isTicked(c)) "ticked box" else "empty box")
                i++
                continue
            }
            val isBold = ranges.any { i in it }
            var end = i + 1
            while (end < line.length && !AgreementBoxes.isBox(line[end]) && ranges.any { end in it } == isBold) end++
            if (isBold) withStyle(boldStyle) { append(line.substring(i, end)) } else append(line.substring(i, end))
            i = end
        }
    }
}

/** Download → Share PDF: ACTION_SEND with the generated agreement PDF (FileProvider, cache/agreement/). */
fun shareAgreementPdf(ctx: Context, vm: AppViewModel, f: java.io.File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    val name = vm.company.value.name
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, if (name.isBlank()) "Inspection agreement" else "Inspection agreement — $name")
        clipData = android.content.ClipData.newRawUri(f.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    if (com.vims.app.BuildConfig.DEBUG) android.util.Log.d("VIMS-Share", "ACTION_SEND agreement pdf uri=$uri file=${f.name} bytes=${f.length()}")
    try { ctx.startActivity(Intent.createChooser(send, "Share agreement")) } catch (_: ActivityNotFoundException) { vm.toast("No app available to share the PDF") }
}

/**
 * Edit agreement (company admins only — same permission as Upload), team QA Oct 13: the agreement as its blocks, the same
 * ones the viewer shows (title, paragraphs, bullets, headings, state disclosures, closing), prefilled with the company's
 * edited version or the whole VIMS agreement (company name filled in). The form block (client / property / services / fees
 * lines) and every block with fill-in blanks (`___`) or checkboxes (☐) are LOCKED: read-only with a "Locked" tag, never
 * deleted. Every other block is its own multi-line field; it can be deleted (confirmation) and "Add paragraph" adds one
 * (at the end, or below a block with its + button). Save stores the blocks as JSON ([AgreementBlocks]) on the company record
 * and makes it the agreement in use (an uploaded file is cleared). Leaving with unsaved changes asks first. Filling in the
 * blanks / tapping the checkboxes is the deferred e-sign add-on.
 */
@Composable
fun AgreementEditScreen(vm: AppViewModel, nav: NavHostController) {
    val session by vm.session.collectAsState()
    if (session?.isAdmin == false) {
        LaunchedEffect(Unit) { vm.toast("Only company admins can edit the agreement"); nav.back() }
        return
    }
    val key = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val initial = remember { vm.agreementEditorBlocks() }
    val formLines = remember { vm.agreementFormLines() }
    val draft = remember(key) {
        vm.agreementDrafts.getOrPut(key) { mutableStateListOf<AgreementEditBlock>().apply { initial.forEachIndexed { i, b -> add(AgreementEditBlock(i.toLong(), b)) } } }
    }
    var seq by remember { mutableStateOf((draft.maxOfOrNull { it.id } ?: 0L) + 1) }
    val blocks = draft.map { it.block }
    val dirty = blocks != initial
    var ask by remember { mutableStateOf(false) }
    var deleteId by remember { mutableStateOf<Long?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    val max = AgreementText.MAX_CHARS
    val length = AgreementBlocks.length(blocks)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // LazyColumn rows: 0 = hint, then (form block after the title) one row per block.
    val formAt = if (formLines.isEmpty()) -1 else if (draft.firstOrNull()?.block?.isTitle == true) 1 else 0
    fun rowOf(blockIndex: Int) = 1 + blockIndex + if (formAt in 0..blockIndex) 1 else 0
    fun blockError(b: AgreementDocBlock): String? =
        if (!showErrors || b.locked || b.text.isNotBlank()) null else if (b.isTitle) "Enter the agreement title" else "Enter the text or delete this ${blockKind(b).lowercase()}"
    fun leave() { vm.agreementDrafts.remove(key); nav.back() }
    fun close() { if (dirty) ask = true else leave() }
    fun addParagraph(at: Int) {
        val i = at.coerceIn(0, draft.size)
        draft.add(i, AgreementEditBlock(seq++, AgreementDocBlock("p", "")))
        scope.launch { listState.animateScrollToItem(rowOf(i)) }
    }
    fun save() {
        val bad = draft.indexOfFirst { !it.block.locked && it.block.text.isBlank() }
        if (bad >= 0 || length > max) {
            showErrors = true
            if (bad >= 0) scope.launch { listState.animateScrollToItem(rowOf(bad)) }
            vm.toast(if (bad >= 0) "Fill in or delete the highlighted block" else "Keep the agreement under ${String.format(java.util.Locale.US, "%,d", max)} characters")
            return
        }
        if (!dirty) { vm.toast("No changes to save"); leave(); return }
        vm.saveAgreementText(AgreementBlocks.encode(blocks))
        leave()
    }
    BackHandler(enabled = dirty) { ask = true }
    if (ask) ConfirmDialog(
        "Discard changes?", "Your edits to the agreement haven't been saved.", "Discard",
        onConfirm = { ask = false; leave() }, onDismiss = { ask = false }, danger = true,
    )
    deleteId?.let { id ->
        val b = draft.firstOrNull { it.id == id }?.block
        if (b == null) deleteId = null else ConfirmDialog(
            "Delete this ${blockKind(b).lowercase()}?",
            "It will be removed from your company's agreement when you tap Save.",
            "Delete", onConfirm = { draft.removeAll { it.id == id }; deleteId = null }, onDismiss = { deleteId = null }, danger = true,
        )
    }
    VScreen("Edit agreement", companyName(vm), net(vm), HdrAction(VIcons.back, "Back") { close() }, scroll = false) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
            item(key = "hint") {
                Hint("Your company's copy of the VIMS agreement. Edit any paragraph below, delete one, or add your own. Blocks with fill-in blanks or checkboxes are **locked**, like the form fields. The VIMS agreement itself doesn't change.",
                    Modifier.padding(start = 2.dp, bottom = 10.dp), size = 12.5f)
            }
            draft.forEachIndexed { i, eb ->
                if (i == formAt) item(key = "form") { LockedFormBlock(formLines) }
                item(key = eb.id) {
                    AgreementBlockCard(eb.block, blockError(eb.block),
                        onChange = { t -> val k = draft.indexOfFirst { it.id == eb.id }; if (k >= 0) draft[k] = eb.copy(block = draft[k].block.copy(text = t)) },
                        onDelete = if (eb.block.locked || eb.block.isTitle) null else ({ deleteId = eb.id }),
                        onAddBelow = { addParagraph(draft.indexOfFirst { it.id == eb.id } + 1) })
                }
            }
            if (formAt == 0 && draft.isEmpty()) item(key = "form") { LockedFormBlock(formLines) }
            item(key = "add") {
                VBtn("Add paragraph", { addParagraph(draft.size) }, Modifier.padding(top = 2.dp), BtnKind.Ghost, VIcons.plus)
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            Text("${String.format(java.util.Locale.US, "%,d", length)} / ${String.format(java.util.Locale.US, "%,d", max)}",
                style = T.mono(11.sp, color = if (length > max) V.c1 else V.ink3), modifier = Modifier.align(Alignment.End).padding(top = 4.dp, bottom = 6.dp, end = 2.dp))
            BtnRow {
                VBtn("Cancel", { close() }, Modifier.weight(1f), BtnKind.Ghost)
                VBtn("Save", { save() }, Modifier.weight(1f), icon = VIcons.check)
            }
        }
    }
}

private fun blockKind(b: AgreementDocBlock): String = when (b.t) {
    "title" -> "Title"; "li" -> "Bullet"; "h" -> "Heading"; "state" -> "State disclosure"; else -> "Paragraph"
}

/**
 * One agreement block in the editor: a small type label, then the text — read-only with a "Locked" tag when it holds
 * fill-in blanks / checkboxes, else an editable multi-line field with Delete (not for the title) and + (add a paragraph below).
 */
@Composable
private fun AgreementBlockCard(b: AgreementDocBlock, error: String?, onChange: (String) -> Unit, onDelete: (() -> Unit)?, onAddBelow: () -> Unit) {
    Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().vCard(12.dp, bg = if (b.locked) V.paper2 else V.paper).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((blockKind(b) + (b.state?.let { " · $it" } ?: "")).uppercase(), style = T.mono(9.5.sp, FontWeight.SemiBold, V.ink3),
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (b.locked) Row(
                Modifier.padding(end = 4.dp).clip(RoundedCornerShape(6.dp)).background(V.paper3).padding(horizontal = 7.dp, vertical = 3.dp)
                    .semantics { contentDescription = "Locked: contains form fields" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(VIcons.lock, null, tint = V.ink3, modifier = Modifier.size(11.dp))
                Text("Locked", style = T.mono(10.sp, FontWeight.SemiBold, V.ink2))
            }
            BlockBtn(VIcons.plus, "Add paragraph below", V.ink3, onAddBelow)
            if (onDelete != null) BlockBtn(VIcons.trash, "Delete ${blockKind(b).lowercase()}", V.c1, onDelete)
        }
        Box(Modifier.padding(end = 6.dp, top = 2.dp)) {
            if (b.locked) {
                BoxedText(filledText(b.text), T.ui(13.sp, color = V.ink2, lineHeight = 20.sp), Modifier.fillMaxWidth())
            } else {
                VInput(b.text, onChange, placeholder = if (b.isTitle) "Agreement title" else "Paragraph text", multiline = true, minHeight = 48.dp, textSize = 14f,
                    mono = false, filter = { Filters.agreement(it, AgreementText.MAX_CHARS) }, error = error)
            }
        }
    }
}

@Composable
private fun BlockBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)).clickable(role = Role.Button, onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(16.dp))
    }
}

/** The agreement's form block (client / property / services / fees lines), read-only — printed after the title as is. */
@Composable
private fun LockedFormBlock(lines: List<String>) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).vCard(12.dp, bg = V.paper2).padding(start = 12.dp, end = 10.dp, top = 9.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
            Text("FORM FIELDS", style = T.mono(9.5.sp, FontWeight.SemiBold, V.ink3), modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).background(V.paper3).padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(VIcons.lock, null, tint = V.ink3, modifier = Modifier.size(11.dp))
                Text("Locked", style = T.mono(10.sp, FontWeight.SemiBold, V.ink2))
            }
        }
        Text("Printed after the title on every agreement. Filled in when the client signs.", style = T.ui(11.5.sp, color = V.ink3, lineHeight = 15.sp), modifier = Modifier.padding(bottom = 8.dp))
        BoxedText(filledText(lines, emptyMap()), T.mono(11.sp, color = V.ink2).copy(lineHeight = 18.sp),
            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(V.paper).border(1.dp, V.line, RoundedCornerShape(9.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp).semantics { contentDescription = "Locked form lines: " + lines.joinToString(". ") { it.replace(AgreementBoxes.BOX.toString(), "empty box") } })
    }
}

/**
 * Opens the company's own uploaded agreement (PDF / Word / image) in another app: ACTION_VIEW on a FileProvider URI with the
 * file's real MIME type (QA Oct 14: it couldn't be opened). No app for that type → a toast says so.
 */
fun openOwnAgreement(ctx: Context, vm: AppViewModel) {
    val f = vm.ownAgreementFile()?.takeIf { it.isFile } ?: run { vm.toast("Your agreement file isn't on this device"); return }
    val mime = agreementMime(f.extension)
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (com.vims.app.BuildConfig.DEBUG) android.util.Log.d("VIMS-Share", "ACTION_VIEW own agreement uri=$uri type=$mime")
    try { ctx.startActivity(view) } catch (_: ActivityNotFoundException) {
        vm.toast("No app on this device opens ${f.extension.uppercase().ifEmpty { "this" }} files — install a PDF or document viewer")
    }
}

/** MIME type for an uploaded agreement's extension (MimeTypeMap misses docx on some devices). */
fun agreementMime(ext: String): String = when (ext.lowercase()) {
    "pdf" -> "application/pdf"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "heic" -> "image/heic"
    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase()) ?: "application/pdf"
}
