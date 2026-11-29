package ir.saba.invoice

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import ir.saba.invoice.data.*
import ir.saba.invoice.ui.InvoiceScreen
import ir.saba.invoice.ui.EventsScreen
import ir.saba.invoice.ui.InvoiceCreditGateway
import ir.saba.invoice.ui.invoiceTaxStatus
import ir.saba.invoice.ui.invoiceReceiptLabel
import ir.saba.invoice.ui.defaultInvoicePaymentDate
import ir.saba.invoice.ui.syncInvoicePaymentDate
import ir.saba.invoice.data.identifiers.SuraIdentifier
import ir.saba.invoice.data.identifiers.SuraSavedIdentifierStore
import ir.saba.invoice.security.AccountScope
import org.junit.Assert.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InvoiceScreenTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var db: SabaDatabase
    private val creditGateway = object : InvoiceCreditGateway {
        var remaining = 10L
        val consumedKeys = mutableSetOf<String>()
        val requestedKeys = mutableListOf<String>()
        var failAfterDebit = false
        override suspend fun paidBalance(token: String, companyId: Long) = remaining
        override suspend fun giftBalance(token: String) = 0
        override suspend fun consumePaid(token: String, companyId: Long, invoiceKey: String): Long {
            requestedKeys += invoiceKey
            if (consumedKeys.add(invoiceKey)) remaining--
            if (failAfterDebit) {
                failAfterDebit = false
                throw java.io.IOException("تأیید مصرف دریافت نشد")
            }
            return remaining
        }
        override suspend fun consumeGift(token: String, invoiceKey: String): Int = error("No gift credit in this fixture")
    }
    private val ownerId = "11111111-1111-4111-8111-111111111111"
    private var company = 0L
    private var customer = 0L
    private var invoices by mutableStateOf(emptyList<Invoice>())
    private val surfacedNotices = mutableListOf<String>()

    @Test fun paymentDateDefaultsToInvoiceDateAndCanBeOverridden() {
        val issueDate = "۱۴۰۵/۰۸/۰۹"
        val initial = InvoiceLocalDetails().toJson()
        val defaulted = defaultInvoicePaymentDate(initial, issueDate)
        assertEquals(issueDate, InvoiceLocalDetails.fromJson(defaulted).paymentDate)

        val manualDate = "۱۴۰۵/۰۸/۱۲"
        val manuallyEdited = InvoiceLocalDetails.fromJson(defaulted)
            .copy(paymentDate = manualDate).toJson(preserveInput = true)
        assertEquals(manualDate, InvoiceLocalDetails.fromJson(
            defaultInvoicePaymentDate(manuallyEdited, issueDate)).paymentDate)

        val changedIssueDate = "۱۴۰۵/۰۸/۱۵"
        val synchronized = syncInvoicePaymentDate(manuallyEdited, changedIssueDate)
        assertEquals(changedIssueDate, InvoiceLocalDetails.fromJson(synchronized).paymentDate)
    }

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SabaDatabase::class.java).build()
        company = db.companyDao().insert(Company(purchaserId = ownerId, name = "شرکت", nationalId = "1"))
        customer = db.customerDao().insert(Customer(companyId = company, name = "خریدار"))
        QuotaRepository(db).initializeWallet(ownerId, 10)
        QuotaRepository(db).transferFromMaster(ownerId, company, 10, "seed")
    }
    // The Compose test rule disposes its composition after @After hooks.
    // Closing this in-memory DB in @After races with still-running LaunchedEffects.
    // Its lifetime is limited to this fixture; no persistent file is created.
    @Composable private fun Screen(openEventInvoiceId: Long? = null) {
        MaterialTheme {
            InvoiceScreen(db, ownerId, company, listOf(Customer(id = customer, companyId = company, name = "خریدار")), invoices,
                onChanged = { invoices = db.invoiceDao().forCompany(company) }, onNotice = { surfacedNotices.add(it) }, onEditorActive = {}, availableCharge = 10, creditGateway = creditGateway, openEventInvoiceId = openEventInvoiceId)
        }
    }
    private fun openNew() {
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("اعتبار مودی: 10 | اعتبار هدیه: 0").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("صدور فاکتور جدید").performClick()
        compose.waitUntil(15000){compose.onAllNodesWithText("شماره فاکتور").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("شماره فاکتور").performTextReplacement("۱۲")
        compose.onNodeWithText("تاریخ شمسی، نمونه: ۱۴۰۵/۰۷/۰۲").performTextReplacement("۱۴۰۵/۰۷/۰۲")
    }
    private fun addLine() {
        compose.onNodeWithText("افزودن کالا یا خدمت").performScrollTo().performClick()
        compose.onNodeWithText("شرح کالا یا خدمت").performTextInput("خدمت آزمایشی")
        compose.onNodeWithText("قیمت واحد به ریال").performScrollTo().performTextInput("۱۰۰۰")
        compose.onNodeWithText("درصد مالیات (تا ۲ رقم اعشار)").performScrollTo().performTextInput("۱۰")
        compose.onNodeWithText("ثبت ردیف").performScrollTo().performClick()
        compose.waitForIdle()
        val row = compose.onAllNodesWithTag("invoiceItemRow0", useUnmergedTree = true).fetchSemanticsNodes()
        if (row.isEmpty()) {
            throw AssertionError("ردیف پس از ثبت اضافه نشد؛ درخت رابط:\n" +
                compose.onRoot(useUnmergedTree = true).printToString().take(13000))
        }
    }

    @Test fun copyRegisteredInvoiceOpensNewFormAndCanSaveForAnotherBuyer() {
        val fixture=runBlocking {
            val other=db.customerDao().insert(Customer(companyId=company,name="خریدار دوم"))
            val repo=InvoiceRepository(db)
            val metadata=InvoiceLocalDetails(paymentTrackingNumber="OLD-RECEIPT",paymentDate="1405/07/02",
                buyerBranchCode="OLD-BRANCH",invoiceDescription="شرح مشترک").toJson()
            val id=repo.saveDraft(company,customer,"12","1405/07/02",
                listOf(InvoiceLine(invoiceId=0,description="خدمت قابل تکرار",quantity=2,unitPriceRial=1000,taxRatePercent=10)),
                localDetailsJson=metadata)
            repo.finalizeDraft(company,id)
            invoices=db.invoiceDao().forCompany(company)
            Triple(id,other,repo.detailsForCompany(company,id))
        }
        compose.setContent {
            var request by remember { mutableStateOf<Long?>(fixture.first) }
            MaterialTheme {
                InvoiceScreen(db,ownerId,company,listOf(
                    Customer(id=customer,companyId=company,name="خریدار"),
                    Customer(id=fixture.second,companyId=company,name="خریدار دوم")),invoices,
                    onChanged={invoices=db.invoiceDao().forCompany(company)},onNotice={surfacedNotices.add(it)},
                    onEditorActive={},creditGateway=creditGateway,copyEventInvoiceId=request,onCopyEventHandled={request=null})
            }
        }
        compose.waitUntil(15000){compose.onAllNodesWithTag("invoiceProfessionalHeader").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("مشتری: خریدار").performScrollTo().assertExists().performClick()
        compose.onNodeWithText("خریدار دوم").performClick()
        compose.onNodeWithTag("invoiceItemRow0").assertExists()
        assertEquals(10L,creditGateway.remaining)
        assertEquals(0,creditGateway.requestedKeys.size)
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000){invoices.size==2}
        runBlocking {
            val repo=InvoiceRepository(db)
            val original=repo.detailsForCompany(company,fixture.first)
            assertEquals(fixture.third.invoice,original.invoice)
            assertEquals(fixture.third.lines,original.lines)
            val copy=repo.detailsForCompany(company,invoices.single{it.id!=fixture.first}.id)
            assertEquals(fixture.second,copy.invoice.customerId)
            assertEquals("DRAFT",copy.invoice.status)
            assertEquals("ORIGINAL",copy.invoice.subject)
            assertEquals(null,copy.invoice.referenceTaxId)
            assertEquals("13",copy.invoice.invoiceNumber)
            assertEquals(fixture.third.invoice.totalAmountRial,copy.invoice.totalAmountRial)
            assertEquals(fixture.third.lines.single().copy(id=0,invoiceId=0),copy.lines.single().copy(id=0,invoiceId=0))
            val meta=InvoiceLocalDetails.fromJson(copy.invoice.localDetailsJson)
            assertEquals("",meta.paymentTrackingNumber)
            assertEquals(copy.invoice.issueDate,meta.paymentDate)
            assertEquals("",meta.buyerBranchCode)
            assertEquals("شرح مشترک",meta.invoiceDescription)
            assertEquals(0,db.officialSubmissionDao().forCompany(company).size)
        }
        assertEquals(9L,creditGateway.remaining)
        assertEquals(1,creditGateway.consumedKeys.size)
    }

    @Test fun draftFromInvoicesSectionQuickActionEditsWithoutChangingIdentityAndCredit() {
        val draft=runBlocking {
            val repo=InvoiceRepository(db)
            val line=listOf(InvoiceLine(invoiceId=0,description="خدمت",quantity=1,unitPriceRial=1000,taxRatePercent=10))
            val draft=repo.saveDraft(company,customer,"1000000002","1405/08/12",line)
            val finalized=repo.saveDraft(company,customer,"1000000003","1405/08/12",line)
            repo.finalizeDraft(company,finalized)
            invoices=db.invoiceDao().forCompany(company)
            draft
        }
        val before=runBlocking{db.quotaDao().useForInvoice(draft)}
        compose.setContent {
            MaterialTheme {
                InvoiceScreen(db,ownerId,company,listOf(Customer(id=customer,companyId=company,name="خریدار")),invoices,
                    onChanged={invoices=db.invoiceDao().forCompany(company)},onNotice={surfacedNotices.add(it)},
                    onEditorActive={},creditGateway=creditGateway,copyEventInvoiceId=draft,
                    onCopyEventHandled={},eventQuickAction="EDIT")
            }
        }
        compose.waitUntil(15000){compose.onAllNodesWithTag("invoiceProfessionalHeader").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("invoiceItemRow0").assertExists()
        assertEquals(10L,creditGateway.remaining)
        assertEquals(0,creditGateway.requestedKeys.size)
        runBlocking{
            assertEquals("1000000002",db.invoiceDao().byId(draft)!!.invoiceNumber)
            assertEquals("DRAFT",db.invoiceDao().byId(draft)!!.status)
            assertEquals(before,db.quotaDao().useForInvoice(draft))
            assertEquals(2,db.invoiceDao().forCompany(company).size)
            assertEquals(0,db.officialSubmissionDao().forCompany(company).size)
        }
    }

    @Test fun registrationSectionDoesNotDisplayPreviouslySavedInvoices() {
        runBlocking {
            val id = InvoiceRepository(db).saveDraft(company, customer, "SAVED", "1405/08/20",
                listOf(InvoiceLine(invoiceId = 0, description = "خدمت ثبت‌شده", quantity = 1,
                    unitPriceRial = 1000, taxRatePercent = 10)))
            invoices = db.invoiceDao().forCompany(company)
            check(invoices.any { it.id == id })
        }
        compose.setContent { Screen() }
        compose.onNodeWithText("ثبت صورتحساب جدید").assertExists()
        compose.onNodeWithTag("invoiceNewEntry").assertExists()
        compose.onNodeWithTag("invoiceExcelEntry").assertExists()
        compose.onNodeWithTag("invoiceListScroll").assertDoesNotExist()
        compose.onNodeWithTag("invoiceListSearch").assertDoesNotExist()
        compose.onNodeWithTag("invoiceListCard_${invoices.single().id}").assertDoesNotExist()
    }

    @Test fun invoicesSectionDisplaysPreviouslySavedInvoices() {
        // EventsScreen contains a LazyColumn and the test environment may have
        // ongoing Compose frames; freeze the test clock so Espresso can settle.
        compose.mainClock.autoAdvance = false
        runBlocking {
            InvoiceRepository(db).saveDraft(company, customer, "SAVED", "1405/08/20",
                listOf(InvoiceLine(invoiceId = 0, description = "خدمت ثبت‌شده", quantity = 1,
                    unitPriceRial = 1000, taxRatePercent = 10)))
            invoices = db.invoiceDao().forCompany(company)
        }
        compose.setContent {
            MaterialTheme {
                EventsScreen(invoices,
                    customers = listOf(Customer(id = customer, companyId = company, name = "خریدار")))
            }
        }
        compose.onNodeWithText("فاکتورها").assertExists()
        compose.onNodeWithText("صورتحساب خریدار").assertExists()
    }

    @Test fun professionalInvoiceEditorKeepsSectionsAndSaveVisible() {
        compose.setContent { Screen() }
        openNew()
        compose.onNodeWithTag("invoiceProfessionalHeader").assertExists()
        compose.onNodeWithTag("invoiceWorkflowProgress").assertExists()
        compose.onNodeWithTag("invoiceSupportedTaxFormat").assertExists()
        compose.onNodeWithTag("invoiceQuickPreview").assertIsNotEnabled()
        compose.onNodeWithTag("invoiceSection۱").assertExists()
        compose.onNodeWithTag("invoiceSection۲").assertExists()
        compose.onNodeWithTag("invoiceSection۳").assertExists()
        compose.onNodeWithTag("invoiceSection۴").assertExists()
        compose.onNodeWithTag("invoiceStickyActionDock").assertExists()
        compose.onNodeWithText("ذخیره پیش‌نویس").assertIsNotEnabled()
        addLine()
        compose.onNodeWithTag("invoiceItemRow0").assertExists()
        compose.onNodeWithTag("invoiceQuickRowActions").assertExists()
        compose.onNodeWithTag("invoiceAccessibleTotals").assertExists()
        compose.onNodeWithTag("invoiceQuickPreview").assertIsEnabled()
        compose.onNodeWithText("ذخیره پیش‌نویس").assertIsEnabled()
        compose.onNodeWithTag("invoiceStickyActionDock").assertExists()
    }

    @Test fun quickPreviewShowsAccountingTotalsWithoutSavingOrConsumingCredit() {
        compose.setContent { Screen() }
        openNew()
        addLine()
        compose.onNodeWithTag("invoiceQuickPreview").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("پیش‌نمایش محلی • ذخیره و ارسال نشده").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("پیش‌نمایش و خروجی صورتحساب").assertExists()
        compose.onNodeWithText("دریافت خروجی PDF").assertDoesNotExist()
        compose.onNodeWithTag("invoiceDirectSend").assertDoesNotExist()
        check(compose.onAllNodesWithText("مبلغ قابل پرداخت", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty())
        assertEquals(10L, creditGateway.remaining)
        assertEquals(0, creditGateway.requestedKeys.size)
        runBlocking { assertEquals(0, db.invoiceDao().forCompany(company).size) }
        compose.onNodeWithText("بازگشت به فاکتور").performScrollTo().performClick()
        compose.onNodeWithText("شماره فاکتور").assertExists()
    }

    @Test fun repositoryDraftEditPreservesSupplementaryPaymentDetails() = runBlocking {
        val original = InvoiceLocalDetails(
            paymentMethod = "کارتخوان", paymentTrackingNumber = "۱۲۳", notes = "یادداشت پیشین"
        ).toJson()
        val repo = InvoiceRepository(db)
        val line = InvoiceLine(invoiceId = 0, description = "خدمت",
            quantity = 1, unitPriceRial = 1000, taxRatePercent = 10)
        val firstId = repo.saveDraft(company, customer, "150", "1405/08/18",
            listOf(line), localDetailsJson = original)
        val loaded = repo.detailsForCompany(company, firstId)
        val updatedId = repo.saveDraft(
            companyId = company, customerId = customer,
            invoiceNumber = loaded.invoice.invoiceNumber,
            issueDate = loaded.invoice.issueDate, lines = loaded.lines,
            existingInvoiceId = firstId,
            localDetailsJson = loaded.invoice.localDetailsJson
        )
        assertEquals(firstId, updatedId)
        val persisted = repo.detailsForCompany(company, updatedId)
        val metadata = InvoiceLocalDetails.fromJson(persisted.invoice.localDetailsJson)
        assertEquals("یادداشت پیشین", metadata.notes)
        assertEquals("کارتخوان", metadata.paymentMethod)
        assertEquals("۱۲۳", metadata.paymentTrackingNumber)
        assertEquals(1, db.invoiceDao().forCompany(company).size)
        assertEquals(10L, creditGateway.remaining)
    }

    @Test fun createsDraftFromPersianInputAndOpensDetails() {
        compose.setContent { Screen() }
        openNew(); addLine()
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) { invoices.size == 1 }
        compose.waitUntil(15000) { compose.onAllNodesWithText("دریافت خروجی PDF").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("پیش‌نمایش و خروجی صورتحساب").assertExists()
        compose.onNodeWithText("جزئیات فاکتور").performScrollTo().performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("فاکتور 12").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(9L, creditGateway.remaining)
        assertEquals(1, creditGateway.consumedKeys.size)
        runBlocking {
            check(db.invoiceLineDao().forInvoice(invoices.single().id).single().description == "خدمت آزمایشی")
            check(invoices.single().status == "DRAFT")
        }
    }

    @Test fun savedDraftWithUnitOpensSingleSendConfirmationAndCancelKeepsDraft() {
        val draftId = runBlocking {
            val id = InvoiceRepository(db).saveDraft(company, customer, "16", "1405/07/02",
                listOf(InvoiceLine(invoiceId = 0, itemCode = "1234567890123",
                    description = "کالا", quantity = 1, unitPriceRial = 1000,
                    taxRatePercent = 10, unitCode = "1627")))
            invoices = db.invoiceDao().forCompany(company)
            id
        }
        compose.setContent { Screen(openEventInvoiceId = draftId) }
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("invoiceDirectSend").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("پیش‌نمایش و خروجی صورتحساب").assertExists()
        compose.onNodeWithTag("invoiceDirectSend").performScrollTo().performClick()
        compose.onNodeWithText("تأیید و ارسال").assertExists()
        compose.onNodeWithText("انصراف").performClick()
        compose.onNodeWithText("نهایی‌سازی صورتحساب").assertDoesNotExist()
        runBlocking {
            assertEquals("DRAFT", db.invoiceDao().forCompany(company).single().status)
            assertEquals(0, db.officialSubmissionDao().forCompany(company).size)
        }
    }

    @Test fun receiptLabelNeverTreatsTaxNumberOrTrackingAsAcceptance() {
        val invoice = Invoice(id = 123, companyId = company, customerId = customer,
            invoiceNumber = "17", issueDate = "1405/07/02", totalAmountRial = 1100,
            taxAmountRial = 100, status = "FINALIZED")
        val row = OfficialSubmission(requestId = "fixture", ownerId = ownerId, companyId = company,
            invoiceId = invoice.id, fiscalId = "A11216", taxId = "A11216" + "0".repeat(16),
            payload = "{}", payloadHash = "fixture", preparedAt = 100)
        assertEquals("آماده؛ ارسال نشده", invoiceReceiptLabel(invoice, row))
        assertEquals("ارسال شده؛ در انتظار پذیرش", invoiceReceiptLabel(invoice, row.copy(state = "SUBMITTED", referenceNumber = "ref")))
        assertEquals("سابقه نیازمند استعلام", invoiceReceiptLabel(invoice.copy(trackingCode = "ref"), null))
        assertEquals("پاسخ موفق؛ پذیرش نیازمند بررسی", invoiceReceiptLabel(invoice, row.copy(state = "ACCEPTED", referenceNumber = "ref")))
        assertEquals("پذیرفته شده در سامانه", invoiceReceiptLabel(invoice, row.copy(state = "ACCEPTED", referenceNumber = "ref", signedReceipt = "signed", protocol = "V2")))
        assertEquals("پذیرفته شده در سامانه", invoiceReceiptLabel(invoice, row.copy(state = "ACCEPTED", referenceNumber = "ref", protocol = "LEGACY", lastError = OfficialReferenceEvidence.LEGACY_BOUND)))
        val reported = row.copy(state = "ACCEPTED", referenceNumber = "ref", protocol = "LEGACY",
            lastError = OfficialReferenceEvidence.LEGACY_UNBOUND)
        assertEquals("پذیرش گزارش‌شده؛ تطبیق مرجع لازم است", invoiceReceiptLabel(invoice, reported))
        check(ir.saba.invoice.ui.needsLegacyReferenceCheck(reported))
        check(!ir.saba.invoice.ui.needsLegacyReferenceCheck(reported.copy(lastError = OfficialReferenceEvidence.LEGACY_BOUND)))
        check(!ir.saba.invoice.ui.needsLegacyReferenceCheck(reported.copy(state = "REJECTED")))
        check(!ir.saba.invoice.ui.needsLegacyReferenceCheck(reported.copy(referenceNumber = null)))
        check(ir.saba.invoice.ui.isLegacyEvidenceMessage(reported))
        check(!OfficialReferenceEvidence.eligible(reported))
        check(!invoiceTaxStatus(reported).contains("نسخه ۲"))
        assertEquals("رد شده در سامانه", invoiceReceiptLabel(invoice, row.copy(state = "REJECTED")))
    }

    @Test fun officialStatusAlwaysDistinguishesLocalDraftFromSignedAcceptance() {
        val row = OfficialSubmission(
            requestId = "fixture", ownerId = ownerId, companyId = company,
            invoiceId = 123, fiscalId = "A11216", taxId = "A11216" + "0".repeat(16),
            payload = "{}", payloadHash = "fixture", preparedAt = 100
        )
        check(invoiceTaxStatus(null).contains("ارسال نشده"))
        check(invoiceTaxStatus(row).contains("ارسال نشده"))
        check(invoiceTaxStatus(row.copy(state = "UNKNOWN")).contains("استعلام"))
        check(invoiceTaxStatus(row.copy(state = "SUBMITTED")).contains("پذیرش نهایی هنوز تأیید نشده"))
        check(!invoiceTaxStatus(row.copy(state = "ACCEPTED")).contains("پذیرفته شده"))
        check(invoiceTaxStatus(row.copy(state = "ACCEPTED", signedReceipt = "test-receipt"))
            .contains("پذیرفته شده"))
        check(invoiceTaxStatus(row.copy(state = "REJECTED")).contains("رد شده"))
    }

    @Test fun switchingAccountDiscardsUnsavedInvoiceFields() {
        var activeOwner by mutableStateOf(ownerId)
        compose.setContent { MaterialTheme {
            InvoiceScreen(db,activeOwner,company,listOf(Customer(id=customer,companyId=company,name="خریدار")),invoices,
                onChanged={},onNotice={},onEditorActive={},creditGateway=creditGateway)
        } }
        openNew();addLine()
        compose.runOnIdle { activeOwner="22222222-2222-4222-8222-222222222222" }
        compose.onNodeWithText("شماره فاکتور").assertDoesNotExist()
        compose.onNodeWithText("1. خدمت آزمایشی").assertDoesNotExist()
        compose.onNodeWithText("صدور فاکتور جدید").assertExists()
    }

    @Test fun zeroCreditAllowsInvoiceScaffoldButCannotCreateOrConsume() {
        creditGateway.remaining = 0
        compose.setContent { Screen() }
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("اعتبار مودی: 0 | اعتبار هدیه: 0").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("صدور فاکتور جدید").performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("شماره فاکتور").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("خلاصه زنده صورتحساب").assertExists()
        compose.onNodeWithText("شماره فاکتور").performTextInput("۱۲")
        compose.onNodeWithText("تاریخ شمسی، نمونه: ۱۴۰۵/۰۷/۰۲").performTextInput("۱۴۰۵/۰۷/۰۲")
        addLine()
        // Totals are intentionally visible both above the wide grid and in the
        // final outline so accountants don't have to swipe to find the sum.
        check(compose.onAllNodesWithText("مبلغ قابل پرداخت", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("اعتبار کافی یا اتصال معتبر به سرور موجود نیست؛ فرم فعلی محفوظ است.").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, creditGateway.requestedKeys.size)
        runBlocking { check(db.invoiceDao().forCompany(company).isEmpty()) }
        compose.onNodeWithText("خلاصه زنده صورتحساب").assertExists()
    }

    @Test fun retryAfterAmbiguousDebitPreservesCreditKey() {
        creditGateway.failAfterDebit = true
        compose.setContent { Screen() }
        openNew(); addLine()
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("تأیید مصرف اعتبار دریافت نشد؛ برای جلوگیری از برداشت تکراری، همین درخواست را ادامه دهید.").fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking { check(db.invoiceDao().forCompany(company).isEmpty()) }
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) { invoices.size == 1 }
        assertEquals(2, creditGateway.requestedKeys.size)
        assertEquals(1, creditGateway.requestedKeys.toSet().size)
        assertEquals(9L, creditGateway.remaining)
    }

    @Test fun restoresUnsavedHeaderAndLinesAfterRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screen() }
        openNew(); addLine()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("شماره فاکتور").assertTextContains("۱۲")
        compose.onNodeWithText("1. خدمت آزمایشی").assertExists()
    }

    @Test fun cancellationRequiresConfirmationAndDoesNotCreateDraft() {
        compose.setContent { Screen() }
        openNew()
        compose.onNodeWithText("انصراف از ویرایش").performClick()
        compose.onNodeWithText("خروج از ویرایش؟").assertExists()
        compose.onNodeWithText("تأیید").performClick()
        compose.onNodeWithText("صدور فاکتور جدید").assertExists()
        runBlocking { check(db.invoiceDao().forCompany(company).isEmpty()) }
    }

    @Test fun pendingInvoiceFromInvoicesSectionOpensManagementAndDisablesUnsafeActions() {
        val pendingId = runBlocking {
            val repo=InvoiceRepository(db)
            val lines=listOf(InvoiceLine(invoiceId=0,description="کالا",quantity=1,unitPriceRial=100,taxRatePercent=10))
            val id=repo.saveDraft(company,customer,"PENDING","1405/07/02",lines)
            repo.finalizeDraft(company,id)
            repo.saveDraft(company,customer,"UNSENT","1405/07/02",lines)
            db.officialSubmissionDao().insert(OfficialSubmission("pending",ownerId,company,id,"ABC123","tax","{}","hash",1,
                state="SUBMITTED",referenceNumber="ref",protocol="LEGACY",lastError="در صف"))
            invoices=db.invoiceDao().forCompany(company)
            id
        }
        compose.setContent { Screen(openEventInvoiceId = pendingId) }
        compose.waitUntil(15000){compose.onAllNodesWithTag("openSubmissionManagement").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("openSubmissionManagement").performScrollTo().performClick()
        compose.onNodeWithTag("manageInquiry").assertIsEnabled()
        compose.onNodeWithTag("manageCancel").assertIsNotEnabled()
        compose.onNodeWithTag("manageRetry").assertIsNotEnabled()
        compose.onNodeWithTag("manageCancellation").assertIsNotEnabled()
        assertEquals(10L,creditGateway.remaining)
    }

    @Test fun acceptedInvoiceHasDetailsWithoutEditOrDeleteActions() {
        val acceptedId = runBlocking {
            val id = InvoiceRepository(db).saveDraft(company, customer, "FINAL", "1405/07/02", listOf(InvoiceLine(invoiceId = 0, description = "کالا", quantity = 1, unitPriceRial = 100, taxRatePercent = 10)))
            InvoiceRepository(db).finalizeDraft(company, id)
            db.officialSubmissionDao().insert(OfficialSubmission("accepted",ownerId,company,id,"ABC123","tax","{}","hash",1,
                state="ACCEPTED",referenceNumber="ref",signedReceipt="receipt",protocol="V2"))
            invoices = db.invoiceDao().forCompany(company)
            id
        }
        compose.setContent { Screen(openEventInvoiceId = acceptedId) }
        compose.waitUntil(15000) { compose.onAllNodesWithText("دریافت خروجی PDF").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("پیش‌نمایش و خروجی صورتحساب").assertExists()
        compose.onNodeWithText("ویرایش پیش‌نویس").assertDoesNotExist()
        compose.onNodeWithText("ویرایش فاکتور").assertDoesNotExist()
        compose.onNodeWithText("اصلاح و ویرایش همین فاکتور").assertDoesNotExist()
        compose.onNodeWithText("حذف پیش‌نویس").assertDoesNotExist()
    }
    @Test fun finalizedUnsentInvoiceOffersEditButNotDelete() {
        val finalizedId = runBlocking {
            val id = InvoiceRepository(db).saveDraft(company, customer, "FINAL", "1405/07/02", listOf(InvoiceLine(invoiceId = 0, description = "کالا", quantity = 1, unitPriceRial = 100, taxRatePercent = 10)))
            InvoiceRepository(db).finalizeDraft(company, id)
            invoices = db.invoiceDao().forCompany(company)
            id
        }
        compose.setContent { Screen(openEventInvoiceId = finalizedId) }
        compose.waitUntil(15000) { compose.onAllNodesWithText("ویرایش فاکتور").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("ویرایش فاکتور").assertExists()
        compose.onNodeWithText("حذف پیش‌نویس").assertDoesNotExist()
    }
    @Test fun invoiceFormOpensWithoutRegisteredCustomerToAllowScaffolding() {
        compose.setContent { MaterialTheme {
            InvoiceScreen(db,ownerId,company,emptyList(),invoices,
                onChanged={},onNotice={},onEditorActive={},creditGateway=creditGateway)
        } }
        compose.onNodeWithText("صدور فاکتور جدید").performClick()
        // Opening the editor reads the pending-credit claim from Room on a
        // coroutine; wait for the actual rendered state rather than racing it.
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("تنظیم صورتحساب جدید").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("مشتری: انتخاب کنید").assertExists()
        compose.onNodeWithText("افزودن کالا یا خدمت").assertExists()
        assertEquals(10L,creditGateway.remaining)
    }


    @Test fun invoiceItemSelectionUsesOnlyCurrentTaxpayersSavedIdentifier() {
        val code = "1234567890123"
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val saved = SuraSavedIdentifierStore(context, AccountScope.of(ownerId))
        try {
            runBlocking {
                saved.save(company, SuraIdentifier(
                    id = code,
                    description = "کالای انتخاب‌شده مؤدی",
                    vat = "9",
                    taxable = "",
                    kind = "کالا",
                    expirationDate = "",
                    source = "ورود از اکسل"
                ))
            }
        } finally {
            saved.close()
        }

        compose.setContent { Screen() }
        openNew()
        compose.onNodeWithText("افزودن کالا یا خدمت").performScrollTo().performClick()
        compose.onNodeWithTag("invoiceSavedIdentifierButton").performScrollTo().performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("invoiceSelectIdentifier_" + code).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("invoiceSelectIdentifier_" + code).performScrollTo().performClick()
        compose.onNodeWithText("شناسه کالا و خدمت").assertTextContains(code)
        compose.onNodeWithTag("invoiceVatRate").assertTextContains("9")
        compose.onNodeWithText("شرح کالا یا خدمت").performScrollTo().performTextReplacement("شرح اختصاصی آزمایشی")
        compose.onNodeWithTag("invoiceUnitPicker").performScrollTo().performClick()
        compose.onNodeWithTag("invoiceUnitSearch").performTextInput("نفر")
        compose.onNodeWithTag("invoiceUnit_16134").performClick()
        compose.onNodeWithTag("invoiceUnitPicker").assertTextContains("نفر-ماه")
        compose.onNodeWithText("16134", substring = true).assertDoesNotExist()
        compose.onNodeWithText("قیمت واحد به ریال").performScrollTo().performTextInput("1000")
        compose.onNodeWithText("ثبت ردیف").performScrollTo().performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("invoiceItemRow0").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) { invoices.size == 1 || surfacedNotices.isNotEmpty() }
        assertEquals("Invoice save failed; UI notices: ${surfacedNotices.joinToString(" | ")}", 1, invoices.size)
        runBlocking {
            val row = db.invoiceLineDao().forInvoice(invoices.single().id).single()
            assertEquals(code, row.itemCode)
            assertEquals("شرح اختصاصی آزمایشی", row.description)
            assertEquals("کالای انتخاب‌شده مؤدی", row.itemTitle)
            assertEquals(9, row.taxRatePercent)
            assertEquals("16134", row.unitCode)
        }
    }


    @Test fun legacyFinalizedInvoiceWithMissingUnitCanNavigateToRecoveryTools() {
        val legacyId = runBlocking {
            val id = InvoiceRepository(db).saveDraft(
                company, customer, "15", "1405/07/02",
                listOf(InvoiceLine(
                    invoiceId = 0, itemCode = "1234567890123",
                    description = "کالا", quantity = 1,
                    unitPriceRial = 1000, taxRatePercent = 10
                ))
            )
            InvoiceRepository(db).finalizeDraft(company, id)
            invoices = db.invoiceDao().forCompany(company)
            id
        }
        var navigations = 0
        compose.setContent { MaterialTheme {
            InvoiceScreen(db, ownerId, company,
                listOf(Customer(id = customer, companyId = company, name = "خریدار")),
                invoices, onChanged = {}, onNotice = {}, onEditorActive = {},
                creditGateway = creditGateway, openEventInvoiceId = legacyId,
                onOpenOfficialSubmission = { navigations++ })
        } }
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("ارسال به سامانه مؤدیان")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("invoiceDirectSend").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, navigations) }
    }


    @Test fun invoiceEditorSavesMixedCashShareAndShowsItOnDetails() {
        compose.setContent { Screen() }
        openNew()
        addLine()
        compose.onNodeWithText("ترکیبی").performScrollTo().performClick()
        compose.onNodeWithText("سهم نقدی از مبلغ کل (ریال)")
            .performScrollTo().performTextInput("۴۰۰")
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) { invoices.size == 1 }
        compose.waitUntil(15000) { compose.onAllNodesWithText("جزئیات فاکتور").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("جزئیات فاکتور").performScrollTo().performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("تسویه: نقدی و نسیه").fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking {
            val stored = db.invoiceDao().byId(invoices.single().id)!!
            assertEquals("MIXED", stored.settlementMode)
            assertEquals(400L, stored.cashPaidRial)
            assertEquals(1100L, stored.totalAmountRial)
        }
    }

    @Test fun correctionPickerExplainsMissingAcceptedReference() {
        compose.setContent { Screen() }
        openNew()
        compose.onNodeWithText("موضوع صورتحساب").performScrollTo()
        compose.onNodeWithTag("chooseCorrectionReference").assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithText("انتخاب فاکتور اصلی برای اصلاح").assertExists()
        compose.onNodeWithText("برای مشتری انتخاب‌شده فاکتور اصلی با پذیرش گزارش‌شده وجود ندارد.",substring=true).assertExists()
        assertEquals(0, creditGateway.consumedKeys.size)
    }


    @Test fun copyLineOpensEditableDuplicateAndPersistsTwoRowsWithOneCreditDebit() {
        compose.setContent { Screen() }
        openNew()
        addLine()
        compose.onNodeWithTag("invoiceSection۳").performScrollTo()
        compose.onNodeWithText("کپی ردیف").performScrollTo().performClick()
        compose.onNodeWithText("شرح کالا یا خدمت")
            .performScrollTo().assertTextContains("خدمت آزمایشی")
        compose.onNodeWithText("ثبت ردیف").performScrollTo().performClick()
        compose.onNodeWithText("2. خدمت آزمایشی").assertExists()
        compose.onNodeWithText("ذخیره پیش‌نویس").performClick()
        compose.waitUntil(15000) { invoices.size == 1 }
        runBlocking {
            val rows = db.invoiceLineDao().forInvoice(invoices.single().id)
            assertEquals(2, rows.size)
            assertEquals(rows[0].itemCode, rows[1].itemCode)
            assertEquals(rows[0].description, rows[1].description)
            assertEquals(2200L, invoices.single().totalAmountRial)
        }
        assertEquals(1, creditGateway.consumedKeys.size)
    }

    @Test fun copyAcceptedReferenceItemsIntoCorrectionDoesNotCreateInvoiceOrDebitCredit() {
        val referenceTaxId = "A11216" + "0".repeat(16)
        runBlocking {
            val id = InvoiceRepository(db).saveDraft(
                company, customer, "11", "1405/07/02",
                listOf(InvoiceLine(
                    invoiceId = 0, itemCode = "1234567890123",
                    description = "کالای مرجع", quantity = 2,
                    unitPriceRial = 1000, taxRatePercent = 10, unitCode = "1627"
                ))
            )
            InvoiceRepository(db).finalizeDraft(company, id)
            db.officialSubmissionDao().insert(OfficialSubmission(
                requestId = java.util.UUID.randomUUID().toString(),
                ownerId = ownerId, companyId = company, invoiceId = id,
                fiscalId = "A11216", taxId = referenceTaxId,
                payload = "{}", payloadHash = "fixture", preparedAt = 100,
                state = "ACCEPTED", referenceNumber = "accepted",
                protocol = "LEGACY", lastError = OfficialReferenceEvidence.LEGACY_BOUND
            ))
            invoices = db.invoiceDao().forCompany(company)
        }
        compose.setContent { Screen() }
        openNew()
        runBlocking { db.moadianDetailsDao().upsert(MoadianDetails(companyId=company,fiscalMemoryId="A11216")) }
        compose.onNodeWithText("موضوع صورتحساب").performScrollTo()
        compose.onNodeWithTag("chooseCorrectionReference").assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("فاکتور 11",substring=true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("فاکتور 11",substring=true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("1. کالای مرجع").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, creditGateway.consumedKeys.size)
        runBlocking {
            assertEquals(1, db.invoiceDao().forCompany(company).size)
        }
    }


    @Test fun persianInvoiceNotesAcceptSpaceHyphenAndHalfSpaceDuringTyping() {
        compose.setContent { Screen() }
        openNew()
        val field=compose.onNodeWithText("توضیحات صورتحساب")
        field.performScrollTo().performClick()
        field.performTextInput("بابت")
        field.performTextInput(" ")
        field.performTextInput("خرید")
        field.performTextInput(" - ")
        field.performTextInput("حساب‌داری")
        field.assertTextContains("بابت خرید - حساب‌داری")
    }

}
