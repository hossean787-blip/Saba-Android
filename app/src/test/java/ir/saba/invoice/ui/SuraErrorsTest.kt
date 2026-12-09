package ir.saba.invoice.ui
import org.junit.Assert.*
import org.junit.Test
class SuraErrorsTest {
 @Test fun distinctKnownReasons(){
    assertTrue(SuraErrors.message(409,"duplicate_payment").contains("قبلاً"))
    assertTrue(SuraErrors.message(403,"forbidden").contains("دسترسی"))
    assertTrue(SuraErrors.message(409,"price_changed").contains("قیمت"))
 }
 @Test fun neverEchoUnknownServerText(){
    assertFalse(SuraErrors.message(500,"secret_token").contains("secret_token"))
    assertFalse(SuraErrors.message(500,"secret_token").contains("HTTP-500"))
 }
 @Test fun timeoutDoesNotExposeException(){
    val message=SuraErrors.describe(java.net.SocketTimeoutException("secret_token"),"fallback")
    assertTrue(message.contains("وضعیت همان درخواست"));assertFalse(message.contains("NET-TIMEOUT"));assertFalse(message.contains("secret_token"))
 }
 @Test fun taxErrorsAreExplainedInPersianWithoutProtocolCodes(){
    val message=SuraErrors.display("SSTID — invalid goods service identifier [E1042]")
    assertTrue(message.contains("شناسه کالا یا خدمت"))
    assertFalse(message.contains("E1042"))
    assertFalse(SuraErrors.display("خطای ناشناخته [HTTP-500]").contains("HTTP-500"))
    assertFalse(SuraErrors.display("E123").contains("E123"))
 }
 @Test fun shortTokensDoNotMatchInsideUnrelatedWords(){
    assertFalse(SuraErrors.display("timestamp format rejected").contains("تعداد یا مقدار"))
    assertFalse(SuraErrors.display("AMOUNT total mismatch").contains("تعداد یا مقدار"))
    assertTrue(SuraErrors.display("field AM is invalid").contains("تعداد یا مقدار"))
    assertTrue(SuraErrors.display("MU — invalid unit").contains("واحد سنجش"))
 }
 @Test fun legacyTechnicalStagesBecomePersian(){
    val text=SuraErrors.display("ارسال انجام نشد؛ مرحله GET_TOKEN ناموفق بود. [NET-TIMEOUT]")
    assertTrue(text.contains("اتصال امن"))
    assertFalse(text.contains("GET_TOKEN"))
    assertFalse(text.contains("NET-TIMEOUT"))
 }

 @Test fun pendingInquiryIsExplainedWithoutProtocolState(){
    val message=SuraErrors.display("status=IN_PROGRESS | packetType=INVOICE.V01")
    assertTrue(message.contains("نتیجه نهایی هنوز دریافت نشده"))
    assertTrue(message.contains("استعلام کنید"))
    assertFalse(message.contains("IN_PROGRESS"))
    assertFalse(message.contains("packetType"))
    assertFalse(message.contains("INVOICE.V01"))
 }
 @Test fun vagueLogicalErrorIsSafeAndActionable(){
    val message=SuraErrors.display("خطای منطقی دریافت نشد؛ packetType=INVOICE.V01")
    assertTrue(message.contains("علت دقیق خطا"))
    assertTrue(message.contains("مجدداً ارسال نکنید"))
    assertFalse(message.contains("packetType"))
    assertFalse(message.contains("INVOICE.V01"))
 }

 @Test fun cancellationPropagates(){
    try{SuraErrors.describe(kotlinx.coroutines.CancellationException(),"fallback");fail("cancel swallowed")}catch(_:kotlinx.coroutines.CancellationException){}
 }
}