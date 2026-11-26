package com.exaapk.app.data.exa

/**
 * Language instructions shared by both backends. Exa's answer models otherwise drift to the
 * language of the sources, of an earlier turn or of our English prompt scaffolding.
 */
internal object AnswerLanguage {
    /** For the prompt of an answer. "Latest question" matters in a follow-up, where the query also carries earlier turns. */
    const val RULE =
        "Language: write the entire answer in the language the user's latest question is written in, " +
            "even when the sources, the earlier conversation or these instructions are in another language. " +
            "Use a different language only when the user explicitly asks for it."

    /** For prompts that generate follow-up questions about [RULE]'s "latest question". */
    const val RELATED_RULE = "Write the follow-up questions in the same language as the user's latest question."
}
