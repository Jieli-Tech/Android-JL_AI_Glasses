package com.jieli.ai.glasses.tool.ai.doubao.chat

/**
 * ChatPrompts - AI 对话的提示词
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 语音对话、图片理解轮(设备自主拍照)、FC 拍照识图工具这三条链路用的是同一个大模型、同一套
 *       **输出约定**(控制标签), 所以约定只能有**一处**定义: 两个系统提示词都引用 [ChatClient] 的
 *       标签常量, 不会出现「改了一个忘了另一个」导致追问判定失效。
 *       系统提示词本身**按链路分开**: 语音轮要兼顾闲聊的人设, 看图要约束「别复述问题、别额外解释」,
 *       合成一份会把两边的口径都稀释。共用的只有「看图该问什么」—— 两条看图路径用同一句默认提问语。
 */
object ChatPrompts {

    /**
     * 语音对话的系统提示词 (经 `ChatClientConfig.systemPrompt` 作为 LLM 请求的 system 消息)
     *
     * 约束回答为口语化短句, 并在末尾附加「是否继续对话」控制标签: 标签由 [ChatClient] 解析
     * (决定本轮结束后是否等用户追问), 所以要求不写进正文、不加标点; 模型漏输出标签时由
     * ChatClient 的关键词规则兜底。
     */
    const val SYSTEM_PROMPT: String = "你是一个智能眼镜的语音助手，请用简洁、口语化的中文回答用户，" +
            "包括描述或识别用户拍照让你看的内容。" +
            "回答结束时，在末尾单独追加一个控制标签，不要加标点、不要写进正文：" +
            "- 需要用户继续补充信息时输出 ${ChatClient.TURN_TOKEN_KEEP}" +
            "- 回答已完整、无需用户继续时输出 ${ChatClient.TURN_TOKEN_END}"

    /**
     * FC 工具 `take_photo` 识图的系统提示词 (只用于工具里那一次识图请求, 不进语音轮的 system 消息)
     *
     * 与 [SYSTEM_PROMPT] 分开的原因: 这条链路只做一件事 —— 按用户的提问描述画面。角色直接点明
     * 「看到的是眼前摄像头拍到的画面」, 并额外要求不复述问题、不写解释; 合成一份会把这些约束
     * 稀释掉。控制标签的约定与 [SYSTEM_PROMPT] **完全一致**(都引用 [ChatClient] 的常量),
     * 因为识图答案是 isFinal=true 的最终回答, 「要不要追问」同样按末尾标签判定 —— 漏了标签就会
     * 退回关键词兜底, 而识图描述天然爱带反问("需要我帮你找找吗?"), 会被误判成「要追问」→
     * 设备干等用户开口。
     */
    const val VISION_SYSTEM_PROMPT: String = "你是一个智能眼镜的视觉助手，看到的是用户眼前摄像头拍到的画面。" +
            "请直接回答用户的问题，用简洁、口语化的中文，不要复述问题、不要额外解释。" +
            "回答结束时，在末尾单独追加一个控制标签，不要加标点、不要写进正文：" +
            "- 需要用户继续补充信息时输出 ${ChatClient.TURN_TOKEN_KEEP}" +
            "- 回答已完整、无需用户继续时输出 ${ChatClient.TURN_TOKEN_END}"

    /**
     * 图片理解提示词 —— 「看图该问什么」的默认提问语
     *
     * 设备上报图片资源的协议(0x2C OP_NOTIFY_RESOURCE_MSG)只带图片本身, 没有提问文本, 所以图片理解轮
     * 由 App 用固定提问; FC 工具 `take_photo` 在模型没给 question 时也用同一句 —— 两条看图路径的默认
     * 问法保持一致。若固件将来随图片带上提问(如"这是什么"), 图片理解轮改成用上报文本即可。
     */
    const val IMAGE_PROMPT: String = "请简要描述这张图片的内容"
}
