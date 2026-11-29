package ir.saba.invoice.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import ir.saba.invoice.data.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class OfficialSubmissionServiceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val account = AccountScope.of("11111111-1111-4111-8111-111111111111")
    private val now = Instant.parse("2026-11-03T16:00:00Z").toEpochMilli()
    private val name = "official-${UUID.randomUUID()}.db"
    private lateinit var db: SabaDatabase
    private lateinit var credentials: TaxpayerCredentialRepository
    private lateinit var api: FakeApi
    private lateinit var service: OfficialSubmissionService
    private var company = 0L
    private var invoice = 0L
    private val wrapping = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    companion object {
        private val customerKey by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
        private val organizationKey by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    }
    private fun open() {
        db=Room.databaseBuilder(context,SabaDatabase::class.java,name).build()
        val prefs=context.getSharedPreferences(name,0)
        credentials=TaxpayerCredentialRepository(db,account,prefs,TaxpayerKeyVault{wrapping})
        service=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now}
    }
    @Before fun setup()=runBlocking {
        api=FakeApi();open()
        company=db.companyDao().insert(Company(purchaserId=account.ownerId,name="فروشنده",nationalId="1",economicId="12345678901"))
        db.moadianDetailsDao().upsert(MoadianDetails(companyId=company,fiscalMemoryId="A11216"))
        val buyer=db.customerDao().insert(Customer(companyId=company,name="خریدار",nationalId="12345678901",economicId="12345678901"))
        invoice=db.invoiceDao().insert(Invoice(companyId=company,customerId=buyer,invoiceNumber="12",issueDate="1405/08/12",totalAmountRial=2200,taxAmountRial=200,status="FINALIZED"))
        db.invoiceLineDao().insertAll(listOf(InvoiceLine(invoiceId=invoice,itemCode="2710000138624",description="کالا",quantity=2,unitPriceRial=1000,taxRatePercent=10)))
        credentials.save(company,TestCertificates.pem(customerKey),TestCertificates.certificate(customerKey),now)
        Unit
    }
    @After fun close(){db.close();context.deleteDatabase(name);context.getSharedPreferences(name,0).edit().clear().commit()}
    private suspend fun prepare()=service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164").also { api.row=it }
    private suspend fun reject(action:suspend()->Unit){try{action();fail("Expected rejection")}catch(_:IllegalArgumentException){}catch(_:IllegalStateException){}}
    private inner class FakeApi:OfficialTaxTransport {
        lateinit var row:OfficialSubmission
        var posts=0;var gets=0;var nonces=0;var inquiries=0
        val inquiryStatuses=mutableListOf<String>()
        var lost=false;var status="SUCCESS";var corrupt=false;var wrongUid=false;var wrongTax=false;var metadataFailure=false
        var body=""
        var postGate:CompletableDeferred<Unit>?=null
        override suspend fun request(method:String,path:String,token:String?,body:String?):String {
            if(method=="POST") {
                posts++;this.body=body!!
                assertEquals("SENDING",db.officialSubmissionDao().byId(row.requestId)!!.state)
                postGate?.await()
                if(lost) throw java.io.IOException("lost response")
                return JSONObject().put("result",JSONArray().put(JSONObject().put("uid",if(wrongUid) "another" else row.requestId).put("referenceNumber","official-reference"))).toString()
            }
            gets++
            if(path.startsWith("nonce")) return JSONObject().put("nonce","challenge-${++nonces}").put("expDate",Instant.ofEpochMilli(now+30000).toString()).toString()
            assertFalse(token.isNullOrBlank())
            if(path=="server-information") {
                if(metadataFailure) throw java.io.IOException("offline")
                return JSONObject().put("serverTime",now).put("publicKeys",JSONArray().put(JSONObject().put("algorithm","RSA").put("purpose",1).put("id","organization-key").put("key",Base64.getEncoder().encodeToString(organizationKey.public.encoded)))).toString()
            }
            inquiries++
            assertTrue(path.startsWith("inquiry-by-uid?"));assertTrue(path.contains("start="));assertTrue(path.contains("uidList=${row.requestId}"))
            val signedPayload=JSONObject().put("referenceNumber","official-reference").put("clientId",row.fiscalId).put("taxId",if(wrongTax) "OTHER" else row.taxId).put("receivedDate",Instant.ofEpochMilli(now-1000).toString())
            val encoder=Base64.getUrlEncoder().withoutPadding()
            val header=JSONObject().put("alg","RS256").put("sigT",Instant.ofEpochMilli(now).toString())
            val input=encoder.encodeToString(header.toString().toByteArray())+"."+encoder.encodeToString(signedPayload.toString().toByteArray())
            val signature=Signature.getInstance("SHA256withRSA").run{initSign(if(corrupt) customerKey.private else organizationKey.private);update(input.toByteArray());sign()}
            val signed=input+"."+encoder.encodeToString(signature)
            return JSONArray().put(JSONObject().put("uid",if(wrongUid) "other" else row.requestId).put("fiscalId",row.fiscalId).put("referenceNumber","official-reference").put("status",if(inquiryStatuses.isEmpty()) status else inquiryStatuses.removeAt(0)).put("sign",signed)
                .put("data",JSONObject().put("error",JSONArray().put(JSONObject().put("code","E123"))))).toString()
        }
    }
    @Test fun managementCancellationPreservesReservedIdentityAndBlocksPosting()=runBlocking {
        val row=prepare()
        InvoiceRepository(db).cancelNeverSent(company,invoice,account.ownerId)
        assertEquals("CANCELLED",db.invoiceDao().byId(invoice)?.status)
        assertEquals("RESERVED",db.officialSubmissionDao().byId(row.requestId)?.state)
        assertEquals("LOCAL_CANCEL",db.submissionAuditDao().recent(invoice,account.ownerId,company).single().kind)
        reject { service.submitAndInquire(row.requestId) }
        assertEquals(0,api.posts)
    }

    @Test fun managementCannotCancelPendingOrAcceptedDocument()=runBlocking {
        val row=prepare()
        service.submit(row.requestId)
        reject { InvoiceRepository(db).cancelNeverSent(company,invoice,account.ownerId) }
        assertEquals("SUBMITTED",db.officialSubmissionDao().byId(row.requestId)?.state)
        assertEquals("FINALIZED",db.invoiceDao().byId(invoice)?.status)
        service.inquire(row.requestId)
        reject { InvoiceRepository(db).cancelNeverSent(company,invoice,account.ownerId) }
        assertEquals("ACCEPTED",db.officialSubmissionDao().byId(row.requestId)?.state)
        val audit=db.submissionAuditDao().recent(invoice,account.ownerId,company)
        assertEquals(setOf("SEND_START","ACK","INQUIRY"),audit.map{it.kind}.toSet())
        assertEquals(3,audit.size)
        assertTrue(db.submissionAuditDao().recent(invoice,"foreign",company).isEmpty())
        assertEquals(1,api.posts)
    }

    @Test fun oneClickSendImmediatelyInquiresAndPersistsSignedAcceptance()=runBlocking {
        val prepared=prepare()
        val states=mutableListOf<String>()
        val result=service.submitAndInquire(prepared.requestId) { states.add(it.state) }
        assertEquals(listOf("SUBMITTED","ACCEPTED"),states)
        assertEquals("ACCEPTED",result.state)
        assertNotNull(result.signedReceipt)
        assertEquals(1,api.posts)
        assertEquals(1,api.inquiries)
        assertEquals(result,db.officialSubmissionDao().byId(prepared.requestId))
        assertEquals("official-reference",db.invoiceDao().byId(invoice)?.trackingCode)
        reject { service.submitAndInquire(prepared.requestId) }
        assertEquals(1,api.posts)
    }

    @Test fun oneClickSendPersistsRejectionAndStopsInquiry()=runBlocking {
        val prepared=prepare()
        api.status="FAILED"
        val result=service.submitAndInquire(prepared.requestId)
        assertEquals("REJECTED",result.state)
        assertTrue(result.lastError.orEmpty().contains("E123"))
        assertEquals(1,api.posts)
        assertEquals(1,api.inquiries)
        assertEquals(result,db.officialSubmissionDao().byId(prepared.requestId))
    }

    @Test fun oneClickSendReconcilesLostAcknowledgementWithoutAnotherPost()=runBlocking {
        val prepared=prepare()
        api.lost=true
        val states=mutableListOf<String>()
        val result=service.submitAndInquire(prepared.requestId) { states.add(it.state) }
        assertEquals(listOf("UNKNOWN","ACCEPTED"),states)
        assertEquals("ACCEPTED",result.state)
        assertEquals(1,api.posts)
        assertEquals(1,api.inquiries)
    }

    @Test fun oneClickSendInquiresOnlyThreeTimesWhenServerRemainsPending()=runBlocking {
        val prepared=prepare()
        api.status="IN_PROGRESS"
        val result=service.submitAndInquire(prepared.requestId)
        assertEquals("SUBMITTED",result.state)
        assertNull(result.signedReceipt)
        assertEquals(1,api.posts)
        assertEquals(3,api.inquiries)
        assertEquals(result,db.officialSubmissionDao().byId(prepared.requestId))
        reject { service.submitAndInquire(prepared.requestId) }
        assertEquals(1,api.posts)
    }

    @Test fun oneClickLegacySendImmediatelyRegistersBoundReferenceWithoutForgedSignedReceipt()=runBlocking {
        credentials.stagePrivateKey(company,TestCertificates.pem(customerKey))
        val prepared=service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164","LEGACY")
        var sends=0
        var queries=0
        service.legacyGateway=object:LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String) =
                LegacyPreparedInvoice("{}",mapOf("requestTraceId" to uid))
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement {
                sends++
                return LegacyInvoiceAcknowledgement(expectedUid,"legacy-one-click")
            }
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String):LegacyInvoiceInquiry {
                queries++
                return LegacyInvoiceInquiry(uid,taxId,"legacy-one-click","SUCCESS",emptyList(),fiscalId)
            }
        }
        val result=service.submitAndInquire(prepared.requestId)
        assertEquals("SUBMITTED",result.state)
        assertFalse(OfficialReferenceEvidence.eligible(result))
        assertNull(result.signedReceipt)
        assertEquals(1,sends)
        assertEquals(0,queries)
        assertEquals("legacy-one-click",db.invoiceDao().byId(invoice)?.trackingCode)
        assertEquals(result,db.officialSubmissionDao().byId(prepared.requestId))
        val checked=service.inquireLegacy(prepared.requestId)
        assertEquals("ACCEPTED",checked.state)
        assertTrue(OfficialReferenceEvidence.eligible(checked))
        assertEquals(1,queries)
    }

    @Test fun legacyPreflightFailurePersistsSafeStageAndNeverPostsInvoice()=runBlocking {
        credentials.stagePrivateKey(company,TestCertificates.pem(customerKey))
        val prepared=service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164","LEGACY")
        var sends=0
        service.legacyGateway=object:LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String):LegacyPreparedInvoice {
                throw LegacyPreflightFailure("دریافت توکن مؤدی (GET_TOKEN)", java.net.SocketTimeoutException("secret"))
            }
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement {
                sends++
                error("unexpected invoice POST")
            }
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String):LegacyInvoiceInquiry =
                error("unexpected inquiry")
        }
        reject { service.submitAndInquire(prepared.requestId) }
        val row=requireNotNull(db.officialSubmissionDao().byId(prepared.requestId))
        assertEquals("PREPARED", row.state)
        assertEquals(0,sends)
        assertNull(row.referenceNumber)
        assertTrue(row.lastError.orEmpty().contains("GET_TOKEN"))
        assertTrue(row.lastError.orEmpty().contains("NET-TIMEOUT"))
        assertFalse(row.lastError.orEmpty().contains("secret"))
    }

    @Test fun futureSelectedTimeBlocksSubmissionBeforeAnyTaxNetworkOrQuotaChange()=runBlocking {
        val original = requireNotNull(db.invoiceDao().byId(invoice))
        val future = InvoiceLocalDetails(
            sendLaterDate = "۱۴۰۵/۰۹/۰۱", sendLaterTime = "۱۸:۰۰"
        ).toJson()
        db.invoiceDao().update(original.copy(localDetailsJson = future))
        val prepared = prepare()
        reject { service.submit(prepared.requestId) }
        assertEquals("PREPARED", db.officialSubmissionDao().byId(prepared.requestId)?.state)
        assertEquals(0, api.gets)
        assertEquals(0, api.posts)
        assertNull(db.invoiceDao().byId(invoice)?.trackingCode)
    }

    private suspend fun acceptedOriginalForReference(): OfficialSubmission {
        val original=prepare()
        assertEquals(1,db.officialSubmissionDao().claim(original.requestId))
        assertEquals(1,db.officialSubmissionDao().resolve(
            original.requestId, "ACCEPTED", "verified-reference", null, "verified-receipt-fixture"))
        return original
    }

    private suspend fun createReferredDocument(
        subject: String, number: String, quantity: Long
    ): Long {
        val old=requireNotNull(db.invoiceDao().byId(invoice))
        val reference=requireNotNull(db.officialSubmissionDao().forInvoice(invoice))
        val id=db.invoiceDao().insert(old.copy(id=0L, invoiceNumber=number,
            issueDate="1405/08/13", subject=subject, referenceTaxId=reference.taxId,
            totalAmountRial=quantity*1100, taxAmountRial=quantity*100,
            trackingCode=null))
        db.invoiceLineDao().insertAll(listOf(InvoiceLine(invoiceId=id,
            itemCode="2710000138624",description="کالا",quantity=quantity,
            unitPriceRial=1000,taxRatePercent=10)))
        return id
    }

    @Test fun acceptedOriginalUnlocksOfficialCorrectionHeaderAndPreservesParentReference()=runBlocking {
        val parent=acceptedOriginalForReference()
        val id=createReferredDocument("CORRECTION","13",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,
            sessionCheck={}){now + 86_400_000}
        val prepared=next.prepare(company,id,"2026-11-04T12:00:00+03:30","164")
        val h=JSONObject(prepared.payload).getJSONObject("header")
        assertEquals(2,h.getInt("ins"))
        assertEquals(parent.taxId,h.getString("irtaxid"))
        assertEquals("PREPARED",prepared.state)
        assertEquals(0,api.posts)
        assertEquals(0,api.gets)
    }

    @Test fun sameDayCorrectionRequiresLaterActualIssueTime()=runBlocking {
        val parent=acceptedOriginalForReference()
        val id=createReferredDocument("CORRECTION","13",2L)
        val local=requireNotNull(db.invoiceDao().byId(id))
        db.invoiceDao().update(local.copy(issueDate="1405/08/12"))
        reject { service.prepare(company,id,"2026-11-03T11:00:00+03:30","164") }
        reject { service.prepare(company,id,"2026-11-03T12:00:00+03:30","164") }
        assertNull(db.officialSubmissionDao().forInvoice(id))
        val row=service.prepare(company,id,"2026-11-03T13:00:00+03:30","164")
        assertEquals(parent.taxId,JSONObject(row.payload).getJSONObject("header").getString("irtaxid"))
        assertEquals("PREPARED",service.reviewPrepared(row.requestId).state)
        assertEquals(0,api.gets)
        assertEquals(0,api.posts)
    }

    @Test fun acceptedOriginalUnlocksOnlyPartialReturnAndRejectsChangedTaxRate()=runBlocking {
        val parent=acceptedOriginalForReference()
        val id=createReferredDocument("RETURN","14",1L)
        val next=OfficialSubmissionService(db,account,credentials,api,
            sessionCheck={}){now + 86_400_000}
        val result=next.prepare(company,id,"2026-11-04T12:00:00+03:30","164")
        val header=JSONObject(result.payload).getJSONObject("header")
        assertEquals(4,header.getInt("ins"))
        assertEquals(parent.taxId,header.getString("irtaxid"))
        assertEquals(1100L,header.getLong("tbill"))
        assertEquals(0,api.posts)
    }

    @Test fun cancellationCreatesOnlyHeaderAndNeedsExplicitReviewBeforePost()=runBlocking {
        val parent = acceptedOriginalForReference()
        val id = createReferredDocument("CANCELLATION","14",2L)
        val next = OfficialSubmissionService(db,account,credentials,api,
            sessionCheck={}){now + 86_400_000}
        val prepared = next.prepare(company,id,"2026-11-04T12:00:00+03:30","")
        assertEquals(parent.taxId, JSONObject(prepared.payload)
            .getJSONObject("header").getString("irtaxid"))
        assertEquals(3, JSONObject(prepared.payload).getJSONObject("header").getInt("ins"))
        assertEquals(0, JSONObject(prepared.payload).getJSONArray("body").length())
        val reviewed = next.reviewPrepared(prepared.requestId)
        assertEquals("PREPARED", reviewed.state)
        assertEquals(0, api.posts)
        assertEquals(0, api.gets)
    }

    @Test fun unacceptedParentCannotCreateOfficialCorrectionOrSend()=runBlocking {
        val parent=prepare()
        val id=createReferredDocument("CORRECTION","13",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,
            sessionCheck={}){now + 86_400_000}
        reject{next.prepare(company,id,"2026-11-04T12:00:00+03:30","164")}
        assertNull(db.officialSubmissionDao().forInvoice(id))
        assertEquals("PREPARED",db.officialSubmissionDao().byId(parent.requestId)?.state)
        assertEquals(0,api.posts);assertEquals(0,api.gets)
    }

    @Test fun signingReadinessIsLocalOnlyAndFailsClosedWithoutCredentials()=runBlocking {
        val ready=service.checkLocalSigningReadiness(company)
        assertEquals("A11216", ready.identity.fiscalMemoryId)
        assertTrue(ready.expiresAtEpochMillis > now)
        assertEquals(0, api.posts)
        assertEquals(0, api.gets)
        val other=OfficialSubmissionService(db, AccountScope.of(
            "22222222-2222-4222-8222-222222222222"), credentials, api,
            sessionCheck={}){now}
        reject { other.checkLocalSigningReadiness(company) }
        credentials.remove(company)
        reject { service.checkLocalSigningReadiness(company) }
        assertEquals(0, api.gets)
    }

    @Test fun creditAndMixedPreparationKeepOfficialSharesWithoutNetwork()=runBlocking {
        val original=requireNotNull(db.invoiceDao().byId(invoice))
        db.invoiceDao().update(original.copy(settlementMode="CREDIT",cashPaidRial=0L))
        val credit=service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164")
        val c=JSONObject(credit.payload).getJSONObject("header")
        assertEquals(2,c.getInt("setm"))
        assertEquals(2000L,c.getLong("insp"))
        assertEquals(0L,c.getLong("cap"))

        val mixedId=db.invoiceDao().insert(original.copy(
            id=0L,invoiceNumber="13",settlementMode="MIXED",cashPaidRial=1100L
        ))
        db.invoiceLineDao().insertAll(listOf(
            InvoiceLine(invoiceId=mixedId,itemCode="2710000138624",
                description="کالا",quantity=2,unitPriceRial=1000,taxRatePercent=10)
        ))
        val mixed=service.prepare(company,mixedId,"2026-11-03T12:00:00+03:30","164")
        val h=JSONObject(mixed.payload).getJSONObject("header")
        assertEquals(3,h.getInt("setm"))
        assertEquals(1000L,h.getLong("cap"))
        assertEquals(1000L,h.getLong("insp"))
        assertEquals(100L,h.getLong("tvop"))
        assertEquals("PREPARED",mixed.state)
        assertEquals(0,api.posts)
        assertEquals(0,api.gets)
    }

    @Test fun acknowledgementIsNotAcceptanceAndSignedInquiryIsBoundToInvoice()=runBlocking {
        val row=prepare();assertEquals("PREPARED",row.state);assertEquals(0,api.posts)
        val sent=service.submit(row.requestId);assertEquals("SUBMITTED",sent.state);assertNull(sent.signedReceipt)
        assertEquals("official-reference",db.invoiceDao().byId(invoice)!!.trackingCode)
        val packet=JSONArray(api.body).getJSONObject(0)
        assertEquals(row.requestId,packet.getJSONObject("header").getString("requestTraceId"))
        assertEquals(row.fiscalId,packet.getJSONObject("header").getString("fiscalId"))
        val parts=packet.getString("payload").split('.')
        assertEquals(5,parts.size)
        val decoder=Base64.getUrlDecoder()
        val rsa=javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        rsa.init(javax.crypto.Cipher.DECRYPT_MODE,organizationKey.private,javax.crypto.spec.OAEPParameterSpec("SHA-256","MGF1",java.security.spec.MGF1ParameterSpec.SHA256,javax.crypto.spec.PSource.PSpecified.DEFAULT))
        val cek=rsa.doFinal(decoder.decode(parts[1]))
        val aes=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(javax.crypto.Cipher.DECRYPT_MODE,javax.crypto.spec.SecretKeySpec(cek,"AES"),javax.crypto.spec.GCMParameterSpec(128,decoder.decode(parts[2])))
        aes.updateAAD(parts[0].toByteArray())
        val jws=String(aes.doFinal(decoder.decode(parts[3])+decoder.decode(parts[4]))).split('.')
        cek.fill(0)
        assertEquals(row.payload,String(decoder.decode(jws[1])))
        assertTrue(Signature.getInstance("SHA256withRSA").run { initVerify(customerKey.public);update((jws[0]+"."+jws[1]).toByteArray());verify(decoder.decode(jws[2])) })
        val accepted=service.inquire(row.requestId)
        assertEquals("ACCEPTED",accepted.state);assertNotNull(accepted.signedReceipt)
        reject{service.submit(row.requestId)}
        assertEquals(1,api.posts);assertNull(db.quotaDao().useForInvoice(invoice))
    }
    @Test fun lostPostResponseSurvivesReopenAndCannotBeResent()=runBlocking {
        val row=prepare();api.lost=true
        assertEquals("UNKNOWN",service.submit(row.requestId).state)
        db.close();open()
        reject{service.submit(row.requestId)}
        assertEquals("ACCEPTED",service.inquire(row.requestId).state)
        assertEquals(1,api.posts)
    }
    @Test fun killedProcessSendingStateCanOnlyBeQueried()=runBlocking {
        val row=prepare();db.officialSubmissionDao().claim(row.requestId)
        db.close();open();reject{service.submit(row.requestId)}
        api.status="IN_PROGRESS";assertEquals("SUBMITTED",service.inquire(row.requestId).state)
        assertEquals(0,api.posts)
    }
    @Test fun forgedSuccessNeverMarksInvoiceAccepted()=runBlocking {
        val row=prepare();service.submit(row.requestId);api.corrupt=true
        assertEquals("UNKNOWN",service.inquire(row.requestId).state)
        assertNull(db.officialSubmissionDao().byId(row.requestId)!!.signedReceipt)
        api.corrupt=false;api.wrongTax=true
        assertEquals("UNKNOWN",service.inquire(row.requestId).state)
    }
    @Test fun notFoundAndTimeoutDoNotEnableBlindRetry()=runBlocking {
        val row=prepare();api.lost=true;service.submit(row.requestId)
        for(status in listOf("NOT_FOUND","TIMEOUT","unexpected")) {
            api.status=status;assertEquals("UNKNOWN",service.inquire(row.requestId).state);reject{service.submit(row.requestId)}
        }
        assertEquals(1,api.posts)
    }
    @Test fun mismatchedAcknowledgementAndInquiryAreUnknown()=runBlocking {
        val row=prepare();api.wrongUid=true
        assertEquals("UNKNOWN",service.submit(row.requestId).state)
        assertEquals("UNKNOWN",service.inquire(row.requestId).state)
    }
    @Test fun failedInquiryRecordsErrorCodeWithoutClaimingSuccess()=runBlocking {
        val row=prepare();service.submit(row.requestId);api.status="FAILED"
        val result=service.inquire(row.requestId)
        assertEquals("REJECTED",result.state);assertTrue(result.lastError!!.contains("E123"));assertNull(result.signedReceipt)
    }
    @Test fun prePostNetworkFailureLeavesPreparedAndAllowsSafeRetry()=runBlocking {
        val row=prepare();api.metadataFailure=true
        try{service.submit(row.requestId);fail("Expected offline")}catch(_:java.io.IOException){}
        assertEquals("PREPARED",db.officialSubmissionDao().byId(row.requestId)!!.state);assertEquals(0,api.posts)
        api.metadataFailure=false;assertEquals("SUBMITTED",service.submit(row.requestId).state)
    }
    @Test fun immutablePreparationAndForeignOwnerAreRejectedBeforeNetwork()=runBlocking {
        val row=prepare();assertEquals(row,prepare())
        reject{service.prepare(company,invoice,"2026-11-03T13:00:00+03:30","164")}
        val other=AccountScope.of("22222222-2222-4222-8222-222222222222")
        val foreign=OfficialSubmissionService(db,other,credentials,api,sessionCheck={}){now}
        reject{foreign.submit(row.requestId)};reject{foreign.history(company)}
        assertEquals(0,api.gets);assertEquals(0,api.posts)
    }
    @Test fun tamperedSubjectWithUpdatedHashNeverReachesTaxServer()=runBlocking {
        val prepared = prepare()
        val forged = JSONObject(prepared.payload)
        // A valid-looking cancellation cannot stand in for an original sale.
        forged.getJSONObject("header").put("ins", 3)
            .put("irtaxid", "A11216" + "0".repeat(16))
        forged.put("body", JSONArray())
        val payload = forged.toString()
        val digest = ir.saba.moadian.SubmissionPreparation.sha256Hex(
            payload.toByteArray(Charsets.UTF_8))
        db.openHelper.writableDatabase.execSQL(
            "UPDATE official_submissions SET payload=?, payloadHash=? WHERE requestId=?",
            arrayOf(payload, digest, prepared.requestId)
        )
        reject { service.submit(prepared.requestId) }
        assertEquals("PREPARED", db.officialSubmissionDao().byId(prepared.requestId)?.state)
        assertEquals(0, api.gets)
        assertEquals(0, api.posts)
    }

    @Test fun forgedCancellationPayloadCannotBypassReviewViaDirectSubmit()=runBlocking {
        val prepared = prepare()
        // Simulate a locally modified, rehashed outbox: a cancellation header
        // must never be submitted alongside sale items or settlement details.
        val forged = JSONObject(prepared.payload)
        forged.getJSONObject("header").put("ins", 3)
            .put("irtaxid", "A11216" + "0".repeat(16))
        val payload = forged.toString()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        db.openHelper.writableDatabase.execSQL(
            "UPDATE official_submissions SET payload=?, payloadHash=? WHERE requestId=?",
            arrayOf(payload, digest, prepared.requestId)
        )
        reject { service.submit(prepared.requestId) }
        assertEquals("PREPARED", db.officialSubmissionDao().byId(prepared.requestId)?.state)
        assertEquals(0, api.gets)
        assertEquals(0, api.posts)
    }

    @Test fun alteredPayloadOrMemoryNeverReachesPost()=runBlocking {
        val row=prepare()
        db.openHelper.writableDatabase.execSQL("UPDATE official_submissions SET payload='{}' WHERE requestId=?",arrayOf(row.requestId))
        reject{service.submit(row.requestId)};assertEquals(0,api.gets)
    }
    @Test fun concurrentSubmitCallsHaveOneNetworkPost()=runBlocking {
        val row=prepare();api.postGate=CompletableDeferred()
        val sending=async { service.submit(row.requestId) }
        while(api.posts==0) yield()
        reject{service.submit(row.requestId)}
        api.postGate!!.complete(Unit)
        assertEquals("SUBMITTED",sending.await().state);assertEquals(1,api.posts)
    }
    @Test fun cancellationAfterSendStartedLeavesRecoverableUnknownState()=runBlocking {
        val row=prepare();api.postGate=CompletableDeferred()
        val sending=launch { service.submit(row.requestId) }
        while(api.posts==0) yield()
        sending.cancelAndJoin()
        assertEquals("UNKNOWN",db.officialSubmissionDao().byId(row.requestId)!!.state)
        reject{service.submit(row.requestId)}
        assertEquals("ACCEPTED",service.inquire(row.requestId).state);assertEquals(1,api.posts)
    }
    @Test fun preparedCanBeDiscardedButSendingCannotBeDeleted()=runBlocking {
        val original=prepare();service.discardPrepared(original.requestId)
        assertEquals("RESERVED",db.officialSubmissionDao().forInvoice(invoice)!!.state)
        val replacement=prepare();assertEquals(original.requestId,replacement.requestId)
        assertEquals(original.taxId,replacement.taxId)
        service.submit(replacement.requestId)
        reject{service.discardPrepared(replacement.requestId)}
        assertNotNull(db.officialSubmissionDao().byId(replacement.requestId))
    }
    @Test fun changedFiscalMemoryBlocksExistingRequestBeforeAnyNetworkCall()=runBlocking {
        val row=prepare();db.moadianDetailsDao().upsert(MoadianDetails(companyId=company,fiscalMemoryId="ABC123"))
        reject{service.submit(row.requestId)};assertEquals(0,api.gets);assertEquals(0,api.posts)
    }

    @Test fun lowerDisplayNumberAfterHigherFiscalSerialKeepsDisplayAndAllocatesFreshTaxId()=runBlocking {
        val oldInvoice=db.invoiceDao().byId(invoice)!!
        db.invoiceDao().update(oldInvoice.copy(invoiceNumber="1000000002"))
        val prior=db.invoiceDao().insert(oldInvoice.copy(id=0,invoiceNumber="2000000001"))
        val high=OfficialSubmission("prior",account.ownerId,company,prior,"A11216",
            ir.saba.moadian.TaxIdGenerator.generate("A11216",2000000001L,now-1000),"{}","hash",now-1000,
            state="SUBMITTED",referenceNumber="old-ref",protocol="LEGACY")
        db.officialSubmissionDao().insert(high)
        val row=prepare()
        assertEquals("1000000002",db.invoiceDao().byId(invoice)!!.invoiceNumber)
        assertEquals(2000000002L,ir.saba.moadian.TaxIdGenerator.validate(row.taxId).serialHex.toLong(16))
        assertEquals(2000000002L,JSONObject(row.payload).getJSONObject("header").getString("inno").toLong(16))
        assertEquals(high,db.officialSubmissionDao().forInvoice(prior))
        assertEquals(row.requestId,service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164").requestId)
        assertEquals(0,api.posts)
    }

    @Test fun sameFiscalSerialCannotBeReusedByChangingDateOrLeadingZeros()=runBlocking {
        prepare()
        val original=db.invoiceDao().byId(invoice)!!
        val duplicate=db.invoiceDao().insert(original.copy(id=0,invoiceNumber="00012",issueDate="1405/08/11"))
        db.invoiceLineDao().insertAll(db.invoiceLineDao().forInvoice(invoice).map{it.copy(id=0,invoiceId=duplicate)})
        reject{service.prepare(company,duplicate,"2026-11-02T12:00:00+03:30","164")}
        assertNull(db.officialSubmissionDao().forInvoice(duplicate));assertEquals(0,api.posts)
    }

    @Test fun oldTrackingCodeCannotBeSubmittedAsANewOfficialRequest()=runBlocking {
        val old=db.invoiceDao().byId(invoice)!!
        db.invoiceDao().update(old.copy(trackingCode="legacy-official-reference"))
        reject{prepare()}
        assertNull(db.officialSubmissionDao().forInvoice(invoice));assertEquals(0,api.posts);assertEquals(0,api.gets)
    }
    @Test fun invoiceTrackingAndOutboxReceiptRollbackTogether()=runBlocking {
        val row=prepare()
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER tracking_failure BEFORE UPDATE OF trackingCode ON invoices BEGIN SELECT RAISE(ABORT,'injected'); END")
        assertEquals("UNKNOWN",service.submit(row.requestId).state)
        assertNull(db.invoiceDao().byId(invoice)!!.trackingCode)
        assertNull(db.officialSubmissionDao().byId(row.requestId)!!.referenceNumber)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER tracking_failure")
        assertEquals("ACCEPTED",service.inquire(row.requestId).state)
        assertEquals("official-reference",db.invoiceDao().byId(invoice)!!.trackingCode)
        assertEquals(row.requestId,service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164").requestId)
        assertEquals(1,api.posts)
    }

    @Test fun legacyPrivateKeyOnlyOutboxIsDurableAndNeverRepostsAfterAmbiguousAck()=runBlocking {
        credentials.stagePrivateKey(company, TestCertificates.pem(customerKey))
        val local = service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164","LEGACY")
        assertEquals("LEGACY",local.protocol)
        assertEquals("PREPARED",local.state)
        assertEquals(0,api.posts);assertEquals(0,api.gets)
        var officialPosts=0
        var inquiries=0
        service.legacyGateway=object: LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String):LegacyPreparedInvoice {
                assertEquals(company,companyId)
                assertEquals("A11216",fiscalId)
                assertEquals(local.requestId,uid)
                assertEquals(local.payload,payload)
                return LegacyPreparedInvoice("{}",mapOf("requestTraceId" to uid))
            }
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement {
                officialPosts++
                assertEquals(local.requestId,expectedUid)
                assertEquals("SENDING",db.officialSubmissionDao().byId(expectedUid)?.state)
                return LegacyInvoiceAcknowledgement(expectedUid,"legacy-reference")
            }
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String):LegacyInvoiceInquiry {
                inquiries++
                return LegacyInvoiceInquiry(uid,taxId,"legacy-reference","SUCCESS",emptyList())
            }
        }
        val sent=service.submitLegacy(local.requestId)
        assertEquals("SUBMITTED",sent.state)
        assertEquals(1,officialPosts)
        reject { service.submitLegacy(local.requestId) }
        assertEquals(1,officialPosts)
        val accepted=service.inquireLegacy(local.requestId)
        assertEquals("ACCEPTED",accepted.state)
        assertNull(accepted.signedReceipt)
        assertTrue(accepted.lastError.orEmpty().contains("رسید امضاشده"))
        assertEquals(1,inquiries)
        assertEquals(0,api.posts);assertEquals(0,api.gets)
        assertEquals("legacy-reference",db.invoiceDao().byId(invoice)?.trackingCode)
    }

    @Test fun pendingLegacyManualInquiryCrossChecksReferenceWithoutReposting()=runBlocking {
        credentials.stagePrivateKey(company,TestCertificates.pem(customerKey))
        val row=service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164","LEGACY")
        var sends=0
        var references=0
        var secondaryStatus="IN_PROGRESS"
        service.legacyGateway=object:LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String)=
                LegacyPreparedInvoice("{}",mapOf("requestTraceId" to uid))
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement {
                sends++;return LegacyInvoiceAcknowledgement(expectedUid,"legacy-reference")
            }
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String)=
                LegacyInvoiceInquiry(uid,null,"legacy-reference","IN_PROGRESS",emptyList())
            override suspend fun inquireByReference(companyId:Long,fiscalId:String,uid:String,taxId:String,reference:String):LegacyInvoiceInquiry {
                references++;assertEquals("legacy-reference",reference)
                return LegacyInvoiceInquiry(uid,null,reference,secondaryStatus,emptyList())
            }
        }
        service.submitLegacy(row.requestId)
        val pending=service.inquireLegacy(row.requestId,true)
        assertEquals("SUBMITTED",pending.state)
        assertTrue(pending.lastError.orEmpty().contains("آخرین استعلام"))
        assertTrue(pending.lastError.orEmpty().contains("استعلام شماره پیگیری: IN_PROGRESS"))
        secondaryStatus="SUCCESS"
        val accepted=service.inquireLegacy(row.requestId,true)
        assertEquals("ACCEPTED",accepted.state)
        assertTrue(OfficialReferenceEvidence.eligible(accepted))
        assertEquals(1,sends)
        assertEquals(2,references)
        assertEquals(0,api.posts)
    }

    private suspend fun legacyReferralParent(explicitFiscal: Boolean): OfficialSubmission {
        credentials.stagePrivateKey(company, TestCertificates.pem(customerKey))
        val parent=service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164","LEGACY")
        service.legacyGateway=object: LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String):LegacyPreparedInvoice {
                return LegacyPreparedInvoice("{}",mapOf("requestTraceId" to uid))
            }
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement =
                LegacyInvoiceAcknowledgement(expectedUid,"legacy-reference")
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String):LegacyInvoiceInquiry =
                LegacyInvoiceInquiry(uid,taxId,"legacy-reference","SUCCESS",emptyList(),
                    if (explicitFiscal) fiscalId else null)
        }
        service.submitLegacy(parent.requestId)
        val accepted=service.inquireLegacy(parent.requestId)
        // Simulate a record persisted by older versions before the relaxed echo handling.
        if(!explicitFiscal) {
            assertEquals(1,db.officialSubmissionDao().confirmLegacyReference(parent.requestId,
                "legacy-reference",OfficialReferenceEvidence.LEGACY_UNBOUND))
        }
        return requireNotNull(db.officialSubmissionDao().byId(accepted.requestId))
    }

    @Test fun legacyBoundReferenceEnablesCertificateFreeCorrection()=runBlocking {
        val parent=legacyReferralParent(true)
        assertTrue(OfficialReferenceEvidence.eligible(parent))
        assertNull(parent.signedReceipt)
        val id=createReferredDocument("CORRECTION","13",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now+86_400_000}
        val row=next.prepare(company,id,"2026-11-04T12:00:00+03:30","164","LEGACY")
        assertEquals(2,JSONObject(row.payload).getJSONObject("header").getInt("ins"))
        assertEquals(parent.taxId,JSONObject(row.payload).getJSONObject("header").getString("irtaxid"))
        assertEquals("LEGACY",next.reviewPrepared(row.requestId).protocol)
        assertEquals(0,api.posts)
    }

    @Test fun legacyBoundReferenceEnablesHeaderOnlyCancellation()=runBlocking {
        val parent=legacyReferralParent(true)
        assertTrue(OfficialReferenceEvidence.eligible(parent))
        val id=createReferredDocument("CANCELLATION","14",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now+86_400_000}
        val row=next.prepare(company,id,"2026-11-04T12:00:00+03:30","","LEGACY")
        val payload=JSONObject(row.payload)
        assertEquals(3,payload.getJSONObject("header").getInt("ins"))
        assertEquals(0,payload.getJSONArray("body").length())
        assertEquals("LEGACY",next.reviewPrepared(row.requestId).protocol)
        assertEquals(0,api.posts)
    }

    @Test fun cancellationOfAcceptedCorrectionUsesLatestReferenceAndDoesNotPostDuringPreparation()=runBlocking {
        val parent=legacyReferralParent(true)
        val correctedId=createReferredDocument("CORRECTION","2000000001",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now+86_400_000}
        val correction=next.prepare(company,correctedId,"2026-11-04T12:00:00+03:30","164","LEGACY")
        assertEquals(1,db.officialSubmissionDao().claim(correction.requestId))
        assertEquals(1,db.officialSubmissionDao().resolve(correction.requestId,"SUBMITTED","correction-ref",null))
        val corrected=db.invoiceDao().byId(correctedId)!!
        val cancelId=db.invoiceDao().insert(corrected.copy(id=0,invoiceNumber="2000000002",
            issueDate="1405/08/14",subject="CANCELLATION",referenceTaxId=correction.taxId,trackingCode=null))
        db.invoiceLineDao().insertAll(db.invoiceLineDao().forInvoice(correctedId).map{it.copy(id=0,invoiceId=cancelId)})
        val third=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now+172_800_000}
        reject{third.prepare(company,cancelId,"2026-11-05T12:00:00+03:30","","LEGACY")}
        assertNull(db.officialSubmissionDao().forInvoice(cancelId))
        assertEquals(1,db.officialSubmissionDao().resolve(correction.requestId,"ACCEPTED","correction-ref",OfficialReferenceEvidence.LEGACY_BOUND))
        val abtal=third.prepare(company,cancelId,"2026-11-05T12:00:00+03:30","","LEGACY")
        val payload=JSONObject(abtal.payload)
        assertEquals(3,payload.getJSONObject("header").getInt("ins"))
        assertEquals(correction.taxId,payload.getJSONObject("header").getString("irtaxid"))
        assertEquals(0,payload.getJSONArray("body").length())
        assertEquals(0,payload.getJSONArray("payments").length())
        assertEquals("PREPARED",third.reviewPrepared(abtal.requestId).state)
        assertEquals(parent,db.officialSubmissionDao().forInvoice(invoice))
        assertEquals("ACCEPTED",db.officialSubmissionDao().forInvoice(correctedId)!!.state)
        assertEquals(0,api.posts)
    }

    @Test fun documentedLegacySuccessWithoutTaxIdCanBindExistingReference()=runBlocking {
        val parent=legacyReferralParent(false)
        assertFalse(OfficialReferenceEvidence.eligible(parent))
        var response=LegacyInvoiceInquiry(parent.requestId,null,"legacy-reference","SUCCESS",emptyList())
        var inquiries=0
        service.legacyGateway=object:LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String):LegacyPreparedInvoice = error("unexpected prepare")
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement = error("unexpected POST")
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String):LegacyInvoiceInquiry {
                inquiries++; return response
            }
        }
        val valid=response
        for (invalid in listOf(valid.copy(referenceNumber=null),valid.copy(referenceNumber="other"),
            valid.copy(uid="other"),valid.copy(fiscalId="WRONG1"),valid.copy(taxId="wrong"),valid.copy(status="PENDING"))) {
            response=invalid
            reject { service.verifyLegacyReference(parent.requestId) }
            assertFalse(OfficialReferenceEvidence.eligible(db.officialSubmissionDao().byId(parent.requestId)!!))
        }
        response=valid
        val verified=service.verifyLegacyReference(parent.requestId)
        assertTrue(OfficialReferenceEvidence.eligible(verified))
        assertNull(verified.signedReceipt)
        assertEquals(parent.taxId,verified.taxId)
        assertEquals(OfficialReferenceEvidence.LEGACY_TRACKING_BOUND,verified.lastError)
        assertEquals(7,inquiries)
        assertEquals(0,api.posts)
        val id=createReferredDocument("CORRECTION","13",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now+86_400_000}
        val prepared=next.prepare(company,id,"2026-11-04T12:00:00+03:30","164","LEGACY")
        assertEquals(parent.taxId,JSONObject(prepared.payload).getJSONObject("header").getString("irtaxid"))
    }

    @Test fun legacyUnverifiedStoredAcceptanceCannotUnlockUntilFreshInquiry()=runBlocking {
        val parent=legacyReferralParent(false)
        assertEquals("ACCEPTED",parent.state)
        assertFalse(OfficialReferenceEvidence.eligible(parent))
        val id=createReferredDocument("CORRECTION","13",2L)
        val next=OfficialSubmissionService(db,account,credentials,api,sessionCheck={}){now+86_400_000}
        reject { next.prepare(company,id,"2026-11-04T12:00:00+03:30","164","LEGACY") }
        assertNull(db.officialSubmissionDao().forInvoice(id))
        assertEquals(0,api.posts)
    }

    @Test fun legacySubmissionNeverDowngradesAnExistingV2Request()=runBlocking {
        credentials.stagePrivateKey(company,TestCertificates.pem(customerKey))
        val prepared=prepare()
        reject { service.prepare(company,invoice,"2026-11-03T12:00:00+03:30","164","LEGACY") }
        reject { service.submitLegacy(prepared.requestId) }
        assertEquals("V2",db.officialSubmissionDao().byId(prepared.requestId)?.protocol)
        assertEquals("PREPARED",db.officialSubmissionDao().byId(prepared.requestId)?.state)
        assertEquals(0,api.posts);assertEquals(0,api.gets)
    }

    @Test fun onlineReadinessOnlyReadsNonceAndOrganizationKeyWithoutPosting()=runBlocking {
        service.checkOnlineReadiness(company)
        assertEquals(2, api.gets)
        assertEquals(0, api.posts)
        assertNull(db.officialSubmissionDao().forInvoice(invoice))
        assertNull(db.invoiceDao().byId(invoice)?.trackingCode)
    }

    @Test fun onlineReadinessFailsClosedWithoutValidServerMetadataOrSession()=runBlocking {
        api.metadataFailure = true
        try {
            service.checkOnlineReadiness(company)
            fail("Expected connectivity failure")
        } catch (_: java.io.IOException) { }
        assertEquals(2, api.gets)
        assertEquals(0, api.posts)
        val unbound=OfficialSubmissionService(db,account,credentials,api){now}
        reject { unbound.checkOnlineReadiness(company) }
        assertEquals(2, api.gets)
        assertEquals(0, api.posts)
    }

    @Test fun missingAppSessionBlocksOutboxHistoryPreparationReviewAndDiscard()=runBlocking {
        val prepared = prepare()
        val unbound = OfficialSubmissionService(db, account, credentials, api) { now }
        reject { unbound.history(company) }
        reject { unbound.prepare(company, invoice, "2026-11-03T12:00:00+03:30", "164") }
        reject { unbound.reviewPrepared(prepared.requestId) }
        reject { unbound.discardPrepared(prepared.requestId) }
        assertEquals("PREPARED", db.officialSubmissionDao().byId(prepared.requestId)?.state)
        assertEquals(0, api.gets)
        assertEquals(0, api.posts)
    }

    @Test fun missingAppSessionNeverStartsOfficialHttp()=runBlocking {
        val row=prepare()
        val unbound=OfficialSubmissionService(db,account,credentials,api){now}
        reject{unbound.submit(row.requestId)}
        assertEquals(0,api.gets);assertEquals(0,api.posts)
    }
    @Test fun expiredAppSessionBetweenMetadataAndPostDoesNotClaimOrSend()=runBlocking {
        val row=prepare()
        // Expire the session immediately after nonce + server metadata reads;
        // unlike a fixed call count, this remains valid when new preflight checks are added.
        val gated=OfficialSubmissionService(db,account,credentials,api,sessionCheck={require(api.gets<2)}){now}
        reject{gated.submit(row.requestId)}
        assertEquals("PREPARED",db.officialSubmissionDao().byId(row.requestId)!!.state)
        assertEquals(0,api.posts);assertTrue(api.gets>0)
    }

    @Test fun unsubmittedPreparationCanBeDiscardedAfterFiscalMemoryChanges()=runBlocking {
        val row=prepare()
        db.moadianDetailsDao().upsert(MoadianDetails(companyId=company,fiscalMemoryId="ABC123"))
        reject{service.submit(row.requestId)}
        service.discardPrepared(row.requestId)
        assertEquals("RESERVED",db.officialSubmissionDao().byId(row.requestId)!!.state)
        assertEquals(row.taxId,db.officialSubmissionDao().byId(row.requestId)!!.taxId);assertEquals(0,api.posts)
    }

    @Test fun neverPostedInvoiceKeepsTaxIdAndOriginalIssueTimestampAcrossEditAndReprepare()=runBlocking {
        val original=prepare()
        InvoiceRepository(db).reopenUnsentForEdit(company,invoice,account.ownerId)
        val reserved=db.officialSubmissionDao().forInvoice(invoice)!!
        assertEquals("RESERVED",reserved.state);assertEquals(original.taxId,reserved.taxId)
        reject { service.submit(original.requestId) }
        val old=db.invoiceDao().byId(invoice)!!
        val changed=db.invoiceLineDao().forInvoice(invoice).map{it.copy(description="شرح اصلاح‌شده")}
        reject { InvoiceRepository(db).saveDraft(company,old.customerId,"13",old.issueDate,changed,invoice) }
        reject { InvoiceRepository(db).saveDraft(company,old.customerId,old.invoiceNumber,"1405/08/13",changed,invoice) }
        InvoiceRepository(db).saveDraft(company,old.customerId,old.invoiceNumber,old.issueDate,changed,invoice)
        // Fixture predates credits; mark its existing exemption before finalization.
        db.legacyQuotaExemptionDao().insert(LegacyQuotaExemption(invoice))
        InvoiceRepository(db).finalizeDraft(company,invoice)
        val refreshed=service.prepare(company,invoice,"2026-11-03T13:00:00+03:30","164")
        assertEquals(original.taxId,refreshed.taxId)
        assertEquals(original.requestId,refreshed.requestId)
        assertEquals(JSONObject(original.payload).getJSONObject("header").getLong("indatim"),
            JSONObject(refreshed.payload).getJSONObject("header").getLong("indatim"))
        assertNotEquals(original.payloadHash,refreshed.payloadHash)
        assertEquals(0,api.posts)
    }

    @Test fun directOnlyBlocksCertificateRoutesBeforeNetworkAndPreservesOldHistory()=runBlocking {
        val row=prepare()
        service.submit(row.requestId)
        val prior=db.officialSubmissionDao().byId(row.requestId)
        val requests=api.gets+api.posts
        val direct=OfficialSubmissionService(db,account,credentials,api,sessionCheck={},directOnly=true){now}
        reject { direct.checkLocalSigningReadiness(company) }
        reject { direct.checkOnlineReadiness(company) }
        reject { direct.inquire(row.requestId) }
        reject { direct.submit(row.requestId) }
        assertEquals(requests,api.gets+api.posts)
        assertEquals(prior,db.officialSubmissionDao().byId(row.requestId))
    }

    @Test fun directCorrectionSendsOwnTaxIdAndOriginalReferenceThroughCertificateFreeGateway()=runBlocking {
        val parent=legacyReferralParent(true)
        val id=createReferredDocument("CORRECTION","13",2L)
        val direct=OfficialSubmissionService(db,account,credentials,api,sessionCheck={},directOnly=true){now+86_400_000}
        val row=direct.prepare(company,id,"2026-11-04T12:00:00+03:30","164","LEGACY")
        assertNotEquals(parent.taxId,row.taxId)
        var posts=0
        direct.legacyGateway=object:LegacyInvoiceGateway {
            override suspend fun prepare(companyId:Long,fiscalId:String,uid:String,payload:String):LegacyPreparedInvoice {
                val h=JSONObject(payload).getJSONObject("header")
                assertEquals(2,h.getInt("ins"));assertEquals(parent.taxId,h.getString("irtaxid"))
                assertEquals(row.taxId,h.getString("taxid"))
                return LegacyPreparedInvoice("{}",mapOf("requestTraceId" to uid))
            }
            override suspend fun send(prepared:LegacyPreparedInvoice,expectedUid:String):LegacyInvoiceAcknowledgement {
                posts++;return LegacyInvoiceAcknowledgement(expectedUid,"correction-reference")
            }
            override suspend fun inquire(companyId:Long,fiscalId:String,uid:String,taxId:String)=
                LegacyInvoiceInquiry(uid,taxId,"correction-reference","SUCCESS",emptyList(),fiscalId)
        }
        val sent=direct.submitAndInquire(row.requestId)
        assertEquals("SUBMITTED",sent.state);assertEquals(1,posts)
        val result=direct.inquireLegacy(row.requestId)
        assertEquals("ACCEPTED",result.state);assertNull(result.signedReceipt)
        assertEquals(parent,db.officialSubmissionDao().byId(parent.requestId))
        assertEquals(0,api.posts);assertEquals(0,api.gets)
    }

}
