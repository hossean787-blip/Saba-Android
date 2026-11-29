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
 @Test fun taxErrorsAreExplainedInPersianWithoutProtocolCodes(){\n    val message=SuraErrors.display("SSTID — invalid goods service identifier [E1042]")\n    assertTrue(message.contains("شناسه کالا یا خدمت"))\n    assertFalse(message.contains("E1042"))\n    assertFalse(SuraErrors.display("خطای ناشناخته [HTTP-500]").contains("HTTP-500"))\n }\n @Test fun cancellationPropagates(){
    try{SuraErrors.describe(kotlinx.coroutines.CancellationException(),"fallback");fail("cancel swallowed")}catch(_:kotlinx.coroutines.CancellationException){}
 }
}
