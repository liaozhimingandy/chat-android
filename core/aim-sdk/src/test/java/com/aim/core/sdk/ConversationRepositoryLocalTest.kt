package com.aim.core.sdk

import com.aim.core.common.AimError
import com.aim.core.model.ConversationIds
import com.aim.core.model.MessageStatus
import com.aim.core.model.OutboxEntry
import com.aim.core.model.RetainedGroup
import com.aim.core.sdk.event.AimSdkEvent
import com.aim.core.storage.SessionVault
import com.aim.core.storage.SettingsStore
import im.aim.sdk.AIMClient
import im.aim.sdk.AIMConversation
import im.aim.sdk.ImApi
import im.aim.sdk.UserApi
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话列表的数据来源与登录态语义：
 * 1. 列表只走 SDK 公开接口 `ImApi.conversations()`（SDK 自己读 aim.db），App 不再直连数据库文件；
 * 2. 退出登录、被踢下线都不清空本机列表，只有换账号才重置界面。
 */
class ConversationRepositoryLocalTest {

    private val uid = "u_demo_20261217"
    private val conn = MutableStateFlow(SdkConnectionState.CLOSED)
    private val events = MutableSharedFlow<AimSdkEvent>(extraBufferCapacity = 8)
    private val sdk = mockk<AimSdkManager>()
    private val settings = mockk<SettingsStore>(relaxed = true)
    private val dissolved = mockk<GroupDissolvedRegistry>(relaxed = true)
    private val vault = mockk<SessionVault>()
    private val client = mockk<AIMClient>()
    private val imApi = mockk<ImApi>()
    private val userApi = mockk<UserApi>()

    private fun cid(peer: String) = ConversationIds.direct(peer, uid)

    private fun conversation(id: String, pinned: Boolean, time: Long) = AIMConversation(
        conversationID = id,
        conversationType = 1,
        showName = id,
        unreadCount = 0,
        faceURL = "",
        userID = ConversationIds.peerOf(id, uid),
        groupID = "",
        recvMsgOpt = 0,
        isPinned = pinned,
        draftText = "",
        latestMsg = "",
        latestMsgSendTime = time,
    )

    private fun repository(
        currentUser: String = uid,
        conversations: List<AIMConversation> = listOf(
            conversation(cid("peer_a"), pinned = false, time = 300),
            conversation(cid("peer_b"), pinned = true, time = 100),
            conversation(cid("peer_c"), pinned = false, time = 200),
        ),
        outboxFailed: Map<String, OutboxEntry> = emptyMap(),
    ): ConversationRepository {
        every { sdk.currentUserID() } returns currentUser
        every { sdk.connectionState } returns conn
        every { sdk.events } returns events
        every { sdk.mapError(any(), any()) } returns AimError(AimError.NETWORK, "无网络")
        coEvery { sdk.ensureClient() } returns client
        every { client.im } returns imApi
        every { client.user } returns userApi
        coEvery { imApi.conversations() } returns conversations
        coEvery { imApi.friends() } returns emptyList()
        coEvery { imApi.groupsInfo(any()) } returns emptyList()
        coEvery { userApi.usersInfo(any()) } returns emptyList()
        every { vault.defaultSession() } returns null
        coEvery { settings.hiddenConversations(any()) } returns emptySet()
        coEvery { settings.manualUnreadConversations(any()) } returns emptySet()
        coEvery { settings.mutedUntil(any()) } returns emptyMap()
        coEvery { settings.outboxFailedOnce(any()) } returns outboxFailed
        coEvery { settings.migrateOutboxConversation(any(), any(), any()) } returns Unit
        every { settings.outboxFailedEntries(any()) } returns flowOf(outboxFailed)
        every { dissolved.retained } returns MutableStateFlow<Map<String, RetainedGroup>>(emptyMap())
        every { dissolved.isSelfQuit(any()) } returns false
        every { dissolved.isRetired(any()) } returns false
        every { dissolved.isKicked(any()) } returns false
        every { dissolved.nameOf(any()) } returns ""
        coEvery { dissolved.ensureLoaded(any()) } returns Unit
        return ConversationRepository(sdk, dissolved, settings, vault)
    }

    @Test
    fun 会话列表通过SDK接口读取并置顶优先排序() = runBlocking {
        val repo = repository()
        repo.refresh()
        delay(150)
        val items = repo.state.value.items
        assertEquals("会话必须来自 SDK 的 im.conversations()", 3, items.size)
        assertEquals("置顶会话必须排第一", cid("peer_b"), items.first().conversationID)
        assertEquals(
            "其余按最后消息时间倒序",
            listOf(cid("peer_a"), cid("peer_c")),
            items.drop(1).map { it.conversationID },
        )
        assertFalse(repo.state.value.loading)
    }

    @Test
    fun 被踢下线或退出登录不会清空本机会话列表() = runBlocking {
        val repo = repository()
        repo.refresh()
        delay(150)
        assertTrue(repo.state.value.items.isNotEmpty())

        conn.value = SdkConnectionState.KICKED
        delay(150)
        assertEquals("被踢下线必须保留本机列表", 3, repo.state.value.items.size)

        conn.value = SdkConnectionState.LOGGED_OUT
        delay(150)
        assertEquals("主动退出也必须保留本机列表", 3, repo.state.value.items.size)
    }

    @Test
    fun 没有登录账号时不会崩溃也不会伪造数据() = runBlocking {
        val repo = repository(currentUser = "", conversations = emptyList())
        repo.refresh()
        delay(100)
        assertTrue(repo.state.value.items.isEmpty())
        assertFalse(repo.state.value.loading)
    }

    @Test
    fun 换账号时清空上一个账号的界面数据() = runBlocking {
        val repo = repository()
        repo.refresh()
        delay(150)
        assertEquals(3, repo.state.value.items.size)

        val other = "u_other"
        every { sdk.currentUserID() } returns other
        val otherCid = ConversationIds.direct("peer_x", other)
        coEvery { imApi.conversations() } returns listOf(conversation(otherCid, pinned = false, time = 10))
        repo.refresh()
        delay(150)
        assertEquals("换账号后只应显示新账号的会话", 1, repo.state.value.items.size)
        assertEquals(otherCid, repo.state.value.items.first().conversationID)
    }

    @Test
    fun 旧格式单聊会话归并到新格式并展示本地发送失败() = runBlocking {
        val legacyID = "si_${uid}_u_peer_old"
        val canonicalID = ConversationIds.direct("u_peer_old", uid)
        val legacy = conversation(legacyID, pinned = false, time = 100).copy(userID = "u_peer_old")
        val failure = OutboxEntry(
            localID = "local_failed_1",
            conversationID = canonicalID,
            kind = "text",
            text = "发不出去",
            content = "发不出去",
            sendTime = 500,
            status = MessageStatus.FAILED,
            error = "发送失败",
        )
        val repo = repository(conversations = listOf(legacy), outboxFailed = mapOf(canonicalID to failure))
        repo.refresh()
        delay(150)
        val items = repo.state.value.items
        assertEquals("旧格式会话应归并成一条 1.1 会话", 1, items.size)
        val item = items.first()
        assertEquals(canonicalID, item.conversationID)
        assertEquals("u_peer_old", item.peerID)
        assertTrue("发件箱里未送达的消息要让消息页显示发送失败", item.failed)
        assertEquals("发件箱里未送达的消息要让消息页显示发送失败原因", "发送失败", item.preview)
        coVerify(atLeast = 1) { settings.migrateOutboxConversation(uid, legacyID, canonicalID) }
    }
}
