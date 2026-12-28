package com.aim.feature.official

import com.aim.core.model.OfficialAccount
import com.aim.core.model.OfficialPost
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 校验官方账号 DTO 解析与「能力 / 权限」判断：
 * - 解析必须严格按服务端 snake_case 字段，不臆造默认能力；
 * - 展示层是否可用，来自 capabilities + my_permissions，而不是 category 硬编码。
 */
class OfficialAccountModelTest {

    private val accountJSON = JSONObject(
        """
        {
          "official_account_id": "oa_test",
          "username": "aim_team",
          "name": "AIM 团队",
          "avatar_url": "",
          "description": "平台官方账号",
          "category": "PLATFORM",
          "verification_status": "VERIFIED",
          "account_status": "ACTIVE",
          "follower_count": 12,
          "post_count": 3,
          "im_user_id": "u_aim_team",
          "followed": true,
          "capabilities": {"post": true, "broadcast": true, "direct_message": true},
          "my_role": "EDITOR",
          "my_permissions": ["account.read", "post.read", "post.write", "post.publish"],
          "notify_policy": {"announcement": true, "marketing": false}
        }
        """.trimIndent(),
    )

    @Test
    fun parsesSnakeCaseAccount() {
        val acc = OfficialAccount.from(accountJSON)
        assertEquals("oa_test", acc.officialAccountID)
        assertEquals("u_aim_team", acc.imUserID)
        assertEquals("PLATFORM", acc.category)
        assertEquals("平台", acc.capabilityLabel())
        assertTrue(acc.verified)
        assertTrue(acc.followed)
        assertEquals(12L, acc.followerCount)
        assertEquals(listOf("account.read", "post.read", "post.write", "post.publish"), acc.myPermissions)
        assertTrue(acc.canPublishPost)
        // 编辑角色没有 broadcast.publish 权限：即便账号开了广播能力也不能广播
        assertFalse(acc.canBroadcast)
        // 通知偏好按服务端返回原样保留：营销已关闭、公告仍开启
        assertEquals(false, acc.notifyPolicy["marketing"])
        assertEquals(true, acc.notifyPolicy["announcement"])
    }

    @Test
    fun capabilityGatesActionsIndependentlyOfCategory() {
        // 企业账号默认没有 broadcast 能力：即使有运营角色也不能广播
        val business = OfficialAccount.from(
            JSONObject(accountJSON.toString())
                .put("category", "BUSINESS")
                .put("my_role", "OWNER")
                .put("my_permissions", JSONArray().put("post.publish").put("broadcast.publish").put("account.read"))
                .put("capabilities", JSONObject().put("post", true).put("broadcast", false)),
        )
        assertEquals(
            listOf("post.publish", "broadcast.publish", "account.read"),
            business.myPermissions,
        )
        assertEquals(true, business.capabilities["post"])
        assertEquals(false, business.capabilities["broadcast"])
        assertTrue(business.canPublishPost)
        assertFalse(business.canBroadcast)
        assertTrue(business.isOperator)
    }

    @Test
    fun regularUserHasNoOperatorRights() {
        val user = OfficialAccount.from(
            JSONObject(accountJSON.toString()).put("my_role", "").put("my_permissions", JSONArray()),
        )
        assertFalse(user.isOperator)
        assertFalse(user.canPublishPost)
    }

    @Test
    fun parsesPostWithMedia() {
        val post = OfficialPost.from(
            JSONObject(
                """
                {
                  "post_id": "op_1",
                  "official_account_id": "oa_test",
                  "title": "v27.1.0-beta 发布",
                  "body": "正文",
                  "content_type": "ANNOUNCEMENT",
                  "status": "PUBLISHED",
                  "visibility": "PUBLIC",
                  "publish_at": 1766000000000,
                  "media": [{"asset_id": "a1", "object_key": "https://file.example/a1.png", "type": "image", "width": 800, "height": 600}],
                  "account": {"official_account_id": "oa_test", "username": "aim_team", "name": "AIM 团队", "category": "PLATFORM", "verification_status": "VERIFIED"}
                }
                """.trimIndent(),
            ),
        )
        assertEquals("op_1", post.postID)
        assertEquals("公告", post.typeLabel)
        assertEquals(1, post.media.size)
        assertEquals("image", post.media[0].type)
        assertEquals(800, post.media[0].width)
        assertEquals("AIM 团队", post.account?.name)
    }
}
