package com.smsrelay.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {

    @Test
    fun `extracts standard chinese 6-digit verification codes`() {
        assertEquals("482913", OtpExtractor.extract("【支付宝】您的验证码为：482913，5分钟内有效，请勿泄露给他人。"))
        assertEquals("9034", OtpExtractor.extract("【快递】取件校验码 9034，请凭码领取。"))
        assertEquals("77482910", OtpExtractor.extract("您的动态码是77482910，请在登录页面输入。"))
        assertEquals("135790", OtpExtractor.extract("【银行】确认码：135790（切勿告知他人）"))
        assertEquals("668822", OtpExtractor.extract("【网盘】提取码: 668822，有效期7天"))
        assertEquals("258046", OtpExtractor.extract("本次操作口令为258046，请勿泄漏。"))
    }

    @Test
    fun `extracts otp placed before chinese or english keywords`() {
        assertEquals("123456", OtpExtractor.extract("【123456】是您的验证码，5分钟内有效。"))
        assertEquals("847291", OtpExtractor.extract("847291 is your verification code."))
        assertEquals("582913", OtpExtractor.extract("G-582913 is your Google verification code."))
    }

    @Test
    fun `extracts english otp keywords case-insensitively`() {
        assertEquals("904218", OtpExtractor.extract("Your OTP code is 904218. Do not share it."))
        assertEquals("4419", OtpExtractor.extract("Security PIN: 4419 for card login"))
        assertEquals("731902", OtpExtractor.extract("One-time passcode = 731902"))
        assertEquals("314159", OtpExtractor.extract("verification: 314159"))
    }

    @Test
    fun `extracts alphanumeric code when no pure numeric code follows keyword`() {
        assertEquals("A8K2M9", OtpExtractor.extract("【系统】您的验证码：A8K2M9，请在5分钟内输入。"))
    }

    @Test
    fun `rejects years dates phone numbers and currency amounts`() {
        assertNull(OtpExtractor.extract("2025年账单已生成，消费金额1234.56元，客服电话400-800-1234。"))
        assertNull(OtpExtractor.extract("【商城】您的验证码已于2025年发送，金额1234.56元，如有疑问致电400-800-1234"))
        assertNull(OtpExtractor.extract("Your code expired on 2026-04-12 at 14:30. Call 13800138000 for help."))
        assertNull(OtpExtractor.extract("您的验证码将在 2026/05/01 失效，退款金额 2345.00元"))
        assertNull(OtpExtractor.extract("Code 2025 is deprecated"))
    }

    @Test
    fun `returns null when no keyword exists or content is blank`() {
        assertNull(OtpExtractor.extract(""))
        assertNull(OtpExtractor.extract("   "))
        assertNull(OtpExtractor.extract("您的快递已到丰巢柜，单号123456。"))
    }
}
