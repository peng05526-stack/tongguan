package com.osfans.trime.voice;

interface IYushuAsr {
    /** 引擎是否已加载完成 */
    boolean isReady();
    /** 开始一次识别会话；返回 false 表示引擎或模型不可用 */
    boolean start();
    /** 送 16kHz 单声道 PCM16LE 数据 */
    void feed(in byte[] pcm16);
    /** 当前实时文本（含已定稿部分） */
    String displayText();
    /** 当前是否检测到端点（一句话说完了） */
    boolean endpoint();
    /** 把当前这句提交定稿 */
    void commitSentence();
    /** 结束并返回最终全文 */
    String finish();
    /** 放弃本次会话 */
    void cancel();
}
