package com.geno1024.ai.worm.android.site

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SiteCookiesMatchesTest {
    @Test
    fun `check urls are matched to the site that owns their host`() {
        assertTrue(SiteCookies.matches(Site.QQ, "https://user.qzone.qq.com/proxy/x?pos=0"))
        assertTrue(SiteCookies.matches(Site.QQ, "https://USER.QZONE.QQ.COM/"))
        assertTrue(SiteCookies.matches(Site.WEIBO, "https://weibo.cn/abc"))
        assertTrue(SiteCookies.matches(Site.WEIBO, "https://weibo.com/u/1"))
        assertTrue(SiteCookies.matches(Site.ZHIHU, "https://api.zhihu.com/people/x"))
    }

    @Test
    fun `lookalike hosts and junk urls do not match`() {
        assertFalse(SiteCookies.matches(Site.QQ, "https://evilqq.com/"))
        assertFalse(SiteCookies.matches(Site.QQ, "https://qq.com.evil.example/"))
        assertFalse(SiteCookies.matches(Site.WEIBO, "https://weibo.com.evil.example/"))
        assertFalse(SiteCookies.matches(Site.QQ, "not a url"))
    }
}
