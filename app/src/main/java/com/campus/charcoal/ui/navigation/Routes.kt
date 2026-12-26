package com.campus.charcoal.ui.navigation

object Routes {
    const val SPLASH = "splash"
    const val ONBOARDING = "onboarding"
    const val PROFILE_SETUP = "profile_setup"
    const val PROFILE_VIEW = "profile_view"
    const val PROFILE_EDIT = "profile_edit"
    const val CONVERSATIONS = "conversations"
    const val CHAT = "chat/{conversationId}"
    const val NEW_CONVERSATION = "new_conversation"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val NEARBY = "nearby"
    const val CONNECTION_STATUS = "connection_status"

    fun chat(conversationId: String): String = "chat/$conversationId"
}
