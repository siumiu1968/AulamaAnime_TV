package com.jing.sakura.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAuthParserTest {
    @Test fun pairingCodeBelongsToTheWebRouteAndNotTheOuterQuery() {
        val code = DeviceCode("device", "ABCD-EFGH", "https://aulama.org/anime/#device-approve", 1000, 1)
        assertEquals("https://aulama.org/anime/#device-approve?code=ABCD-EFGH", code.approvalUrl)
        assertEquals("https://aulama.org/anime/#device-approve?locale=zh&code=ABCD-EFGH",
            code.copy(verificationUri = code.verificationUri + "?locale=zh").approvalUrl)
        assertEquals("https://aulama.org/device?code=ABCD-EFGH",
            code.copy(verificationUri = "https://aulama.org/device").approvalUrl)
    }

    @Test
    fun avatarTierUsesLivePlanWithoutChangingAccountPrivileges() {
        fun parse(fields: String) = DeviceAuthParser.parseAccountPayload("""{"account":{$fields}}""")
        assertEquals(null, parse(""""role":"free"""").avatarTier)
        assertEquals(null, parse(""""role":"premium","plan":"free"""").avatarTier)
        assertEquals(null, parse(""""role":"user","plan":"unknown"""").avatarTier)
        assertEquals(AvatarTier.PRO, parse(""""role":"premium"""").avatarTier)
        assertEquals(AvatarTier.PRO_X2, parse(""""policy":{"plan":"pro_x2"}""").avatarTier)
        assertEquals(AvatarTier.PRO_X5, parse(""""role":"premium","plan":"pro_x5"""").avatarTier)
        assertEquals(AvatarTier.MAX, parse(""""role":"admin"""").avatarTier)
        assertEquals(AvatarTier.SUPER_ADMIN, parse(""""role":"super_admin","plan":"max"""").avatarTier)
        val legacy = parse(""""role":"member","is_super_admin":true""")
        assertEquals(AvatarTier.SUPER_ADMIN, legacy.avatarTier)
        assertEquals("member", legacy.role)
    }

    @Test
    fun deviceCodeExpiresAtBackendDeadline() {
        val result = DeviceAuthParser.parseDeviceCode(
            statusCode = 200,
            body = """{"device_code":"device","user_code":"ABCD-EFGH","verification_uri":"https://aulama.org/device","expires_in":120,"interval":5}""",
            retryAfter = null,
            nowEpochMs = 1_000L
        ) as DeviceCodeRequestResult.Ready

        assertEquals(120L, result.code.remainingSeconds(1_000L))
        assertEquals(1L, result.code.remainingSeconds(120_001L))
        assertTrue(result.code.isExpired(121_000L))
    }

    @Test
    fun mapsPendingExpiredAndRateLimitedStatuses() {
        assertTrue(DeviceAuthParser.parseTokenPoll(202, "", null, 0) is DeviceTokenPollResult.Pending)
        assertTrue(DeviceAuthParser.parseTokenPoll(410, "", null, 0) is DeviceTokenPollResult.Expired)
        val limited = DeviceAuthParser.parseTokenPoll(429, "{\"retry_after\":37}", null, 0)
            as DeviceTokenPollResult.RateLimited
        assertEquals(37L, limited.retryAfterSeconds)
    }

    @Test
    fun parsesAuthorizedAccount() {
        val result = DeviceAuthParser.parseTokenPoll(
            statusCode = 200,
            body = """{"access_token":"secret","token_type":"Bearer","expires_in":3600,"account":{"name":"測試用戶","role":"會員"}}""",
            retryAfter = null,
            nowEpochMs = 0
        ) as DeviceTokenPollResult.Authorized

        assertEquals("secret", result.accessToken)
        assertEquals("測試用戶", result.account.name)
        assertEquals("會員", result.account.role)
    }
}
