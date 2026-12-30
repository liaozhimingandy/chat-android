package com.aim.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 发送失败原因提示的回归测试：黑名单方向、陌生人策略、普通错误不误报。 */
class SendFailureMessagesTest {

    @Test
    fun blockedByPeer_withLocalBlacklist_saysIBlockedPeer() {
        assertEquals(
            "你已将对方拉入黑名单，无法发送消息",
            describeSendFailure(code = 1302, rawMessage = "receiver has blocked you", peerBlockedByMe = true),
        )
    }

    @Test
    fun blockedByPeer_withoutLocalBlacklist_saysPeerBlockedMe() {
        assertEquals(
            "对方已将你拉入黑名单，无法发送消息",
            describeSendFailure(code = 1302, rawMessage = "receiver has blocked you", peerBlockedByMe = false),
        )
    }

    @Test
    fun blockedByPeer_rawServerMessageWithoutCode_stillRecognized() {
        assertEquals(
            "你已将对方拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "BlockedByPeer: receiver has blocked you", peerBlockedByMe = true),
        )
    }

    @Test
    fun blockedByPeer_bareErrorNameWithoutCode_stillRecognized() {
        assertEquals(
            "你已将对方拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "BlockedByPeer", peerBlockedByMe = true),
        )
        assertEquals(
            "对方已将你拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "BlockedByPeer", peerBlockedByMe = false),
        )
    }

    @Test
    fun blockedByPeer_genericChineseRelationMessage_stillDisambiguated() {
        assertEquals(
            "你已将对方拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "消息被拒收：你与对方存在黑名单关系", peerBlockedByMe = true),
        )
        assertEquals(
            "对方已将你拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "消息被拒收：你与对方存在黑名单关系", peerBlockedByMe = false),
        )
    }

    @Test
    fun friendsOnlyPolicy_hasActionableMessage() {
        assertEquals(
            "对方仅接收好友消息，请先添加对方为好友",
            describeSendFailure(code = 1303, rawMessage = "receiver only accepts messages from friends", peerBlockedByMe = false),
        )
    }

    @Test
    fun strangerRejected_andPending_areDistinct() {
        assertEquals(
            "陌生人消息请求待对方接受，暂时无法继续发送",
            describeSendFailure(code = 1405, rawMessage = "message request is pending", peerBlockedByMe = false),
        )
        assertEquals(
            "对方已拒绝你的消息请求，无法发送消息",
            describeSendFailure(code = 1406, rawMessage = "receiver rejected your message request", peerBlockedByMe = false),
        )
    }

    @Test
    fun blockedByPeer_legacyBlockedStatusCode_stillRecognized() {
        assertEquals(
            "你已将对方拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "blocked3", peerBlockedByMe = true),
        )
        assertEquals(
            "对方已将你拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "blocked3", peerBlockedByMe = false),
        )
        assertEquals(
            "对方已将你拉入黑名单，无法发送消息",
            describeSendFailure(code = -1, rawMessage = "blocked", peerBlockedByMe = false),
        )
    }

    @Test
    fun unrelatedNetworkError_returnsNullForFallbackMapping() {
        assertNull(describeSendFailure(code = 10003, rawMessage = "dial tcp timeout", peerBlockedByMe = false))
    }
}
