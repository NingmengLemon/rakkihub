# 定制清单

本分支相对上游的全部定制，一项一个编号。编号按顺序分配；已作废的编号不复用，已作为阶段号登记过的编号段也不复用。

新增定制时先往索引表加一行，再在对应领域文件里写小节。小节回答「改在哪」「为什么改」「移植上游改动时要注意什么」，有测试的补一条测试。移植上游改动时按明细逐项复核，确保定制意图没有被静默丢掉。

一项只占一个顶层编号。项内分阶段推进时用 `C111.1` 这样的子号，不再另起顶层编号。历史登记用过的编号段整体保留，不再用作顶层编号，新项从保留段之后继续。

## 索引

| 编号 | 内容 | 性质 |
| --- | --- | --- |
| C1 | [移除媒体创作与生图](checklist/removals.md#c1) | 移除 |
| C2 | [移除 Firebase Analytics](checklist/removals.md#c2) | 移除 |
| C3 | [移除赞助商推广，并允许删除所有提供商](checklist/removals.md#c3) | 移除 |
| C4 | [清理赞助商图标、README 推广与启动赞助弹窗](checklist/removals.md#c4) | 移除 |
| C5 | [移除 TTS 与 STT（语音合成与语音识别）](checklist/removals.md#c5) | 移除 |
| C6 | [移除聊天回复建议](checklist/removals.md#c6) | 移除 |
| C7 | [应用图标旋转 180 度](checklist/platform.md#c7) | 改造 |
| C8 | [移除 Chatbox 与 Cherry Studio 导入](checklist/removals.md#c8) | 移除 |
| C9 | [移除 S3 备份](checklist/removals.md#c9) | 移除 |
| C10 | [新增从官方 RikkaHub 导入](checklist/data.md#c10) | 新增 |
| C11 | [导出备份显示进度](checklist/data.md#c11) | 新增 |
| C12 | [改包名与应用名](checklist/platform.md#c12) | 改造 |
| C13 | [移除 Firebase 与 google-services](checklist/removals.md#c13) | 移除 |
| C14 | [移除设置页的分享本应用入口，统一品牌文案](checklist/removals.md#c14) | 移除 |
| C15 | [移除更新检查](checklist/removals.md#c15) | 移除 |
| C16 | [清除导出内容里的站点水印](checklist/removals.md#c16) | 移除 |
| C17 | [冻结官方备份的结构快照](checklist/data.md#c17) | 新增 |
| C18 | [新增官方兼容的导出出口](checklist/data.md#c18) | 新增 |
| C19 | [附件按替换语义导入，导入的原始备份留底](checklist/data.md#c19) | 改造 |
| C20 | [导入器读取层](checklist/data.md#c20) | 新增 |
| C21 | [导入器写入层](checklist/data.md#c21) | 新增 |
| C22 | [导入器支持多版本官方快照](checklist/data.md#c22) | 新增 |
| C23 | [导入器接上恢复流程](checklist/data.md#c23) | 新增 |
| C24 | [导入器验收：与独立算出的期望值逐表比对](checklist/data.md#c24) | 新增 |
| C25 | [同版本备份也重写附件路径](checklist/data.md#c25) | 改造 |
| C26 | [整份备份的附件验收](checklist/data.md#c26) | 新增 |
| C27 | [全文索引自检与重建完整性标记](checklist/data.md#c27) | 改造 |
| C28 | [settings 形状校验](checklist/data.md#c28) | 新增 |
| C29 | [备份可选包含工作区文件](checklist/data.md#c29) | 新增 |
| C30 | [官方兼容导出改写附件路径](checklist/data.md#c30) | 改造 |
| C31 | [聊天草稿落盘](checklist/data.md#c31) | 新增 |
| C32 | [附件按内容去重，删除改为摘引用](checklist/data.md#c32) | 新增 |
| C33 | [附件拷贝挪出主线程](checklist/data.md#c33) | 改造 |
| C34 | [备份与工作区文件的拷贝挪出主线程](checklist/data.md#c34) | 改造 |
| C35 | [模型选择支持多关键词搜索](checklist/providers.md#c35) | 改造 |
| C36 | [消息附件引用按相对路径存储](checklist/data.md#c36) | 改造 |
| C37 | [CI 跑格式检查与 JVM 测试](checklist/platform.md#c37) | 改造 |
| C38 | [设置页提示授予本地网络权限](checklist/platform.md#c38) | 新增 |
| C39 | [把 README 收成一份 fork 说明](checklist/platform.md#c39) | 改造 |
| C40 | [导入时附件按内容寻址，归档必须有数据库与设置](checklist/data.md#c40) | 改造 |
| C41 | [备份与恢复按阶段报进度，六个入口互斥](checklist/data.md#c41) | 改造 |
| C42 | [备份页按本应用与官方 RikkaHub 分组](checklist/data.md#c42) | 改造 |
| C43 | [错误卡片默认保留到手动关闭](checklist/chat.md#c43) | 改造 |
| C44 | [上下文压缩的提示词可编辑](checklist/chat.md#c44) | 新增 |
| C45 | [文案范围收成四份](checklist/platform.md#c45) | 改造 |
| C46 | [管理上下文：压缩与截断共用一个入口](checklist/chat.md#c46) | 改造 |
| C47 | [上下文消息数上限的自动边界线](checklist/chat.md#c47) | 改造 |
| C48 | [版本号随提交自动滚动](checklist/platform.md#c48) | 改造 |
| C49 | [分支切换只写 select_index](checklist/chat.md#c49) | 改造 |
| C50 | [生成中定期保存回复节点](checklist/chat.md#c50) | 改造 |
| C51 | [压缩走可见生成轮次](checklist/chat.md#c51) | 改造 |
| C52 | [Claude 缓存断点按官方标准收敛](checklist/providers.md#c52) | 改造 |
| C53 | [Claude 缓存断点按提供商切换](checklist/providers.md#c53) | 改造 |
| C54 | [移除关于页图标点击彩蛋并清理相关死代码](checklist/removals.md#c54) | 移除 |
| C55 | [关于页独立图标](checklist/platform.md#c55) | 改造 |
| C56 | [文档 lint 配置](checklist/platform.md#c56) | 改造 |
| C57 | [请求日志开关持久化](checklist/providers.md#c57) | 改造 |
| C58 | [失败与中断回复状态](checklist/chat.md#c58) | 改造 |
| C59 | [截断流识别与停止结算](checklist/chat.md#c59) | 改造 |
| C60 | [审批期间冻结 turn 上下文](checklist/chat.md#c60) | 改造 |
| C61 | [结构化失败与重试策略](checklist/chat.md#c61) | 改造 |
| C62 | [流式 idle watchdog](checklist/chat.md#c62) | 改造 |
| C63 | [上下文超限自动缩窗](checklist/chat.md#c63) | 撤销 |
| C64 | [移除设置页关于区域的社区与文档入口](checklist/removals.md#c64) | 移除 |
| C65 | [工具中断恢复结果](checklist/chat.md#c65) | 改造 |
| C66 | [消息队列恢复与回插](checklist/chat.md#c66) | 改造 |
| C67 | [进程死亡回复恢复](checklist/chat.md#c67) | 改造 |
| C68 | [压缩孤儿对加载清理与过滤](checklist/chat.md#c68) | 改造 |
| C69 | [停止生成前确认](checklist/chat.md#c69) | 新增 |
| C70 | [消息队列持久化](checklist/chat.md#c70) | 新增 |
| C71 | [错误卡片持久化](checklist/chat.md#c71) | 新增 |
| C72 | [上下文压缩按 token 预算](checklist/chat.md#c72) | 新增 |
| C73 | [发送前上下文裁剪](checklist/chat.md#c73) | 撤销 |
| C74 | [上下文水位与压缩建议](checklist/chat.md#c74) | 新增 |
| C75 | [自动重试次数可调](checklist/chat.md#c75) | 改造（默认关闭） |
| C76 | [重试 attempt 可见化](checklist/chat.md#c76) | 改造 |
| C77 | [错误卡片重试本步](checklist/chat.md#c77) | 永久取消 |
| C78 | [工具失败日志分级](checklist/chat.md#c78) | 改造 |
| C79 | [本地导出默认包含工作区文件](checklist/data.md#c79) | 改造 |
| C80 | [用量成功失败区分与官方 schema 裁剪](checklist/data.md#c80) | 新增 |
| C81 | [压缩面板：高级设置、临时模型与思考继承](checklist/chat.md#c81) | 改造 |
| C82 | [消息 HTML 清洗与 Mermaid 版本统一](checklist/chat.md#c82) | 改造 |
| C83 | [超长 diff 行崩溃修复](checklist/chat.md#c83) | 改造 |
| C84 | [Gemini 独立 thoughtSignature 兼容](checklist/providers.md#c84) | 改造 |
| C85 | [Claude 思考块签名与 redacted_thinking 回放](checklist/providers.md#c85) | 改造 |
| C86 | [思考强度 NOTSET 与 OFF 分离](checklist/providers.md#c86) | 改造 |
| C87 | [OCR 结果按 managed file 持久化，历史图片不再重复识别](checklist/data.md#c87) | 改造 |
| C88 | [Exa 搜索正文长度上限](checklist/data.md#c88) | 改造 |
| C89 | [workspace 前台命令超时后的孤儿进程清理](checklist/workspace.md#c89) | 改造 |
| C90 | [应用图标与可见文案改名 RakkiHub](checklist/platform.md#c90) | 改造 |
| C91 | [关于页链接改指本仓库](checklist/platform.md#c91) | 改造 |
| C92 | [launcher 插画重新对位](checklist/platform.md#c92) | 改造 |
| C93 | [tools/i18n 重写成 Python](checklist/platform.md#c93) | 改造 |
| C94 | [图标收尾：favicon、Web 空状态 logo、清理旧素材](checklist/platform.md#c94) | 改造 |
| C95 | [清理 RikkaHub 提供商残留](checklist/removals.md#c95) | 移除 |
| C96 | [移除发给 OpenRouter 的来源标识头](checklist/removals.md#c96) | 移除 |
| C97 | [Claude step 级请求投影与失败工具事实](checklist/chat.md#c97) | 改造 |
| C98 | [消息操作手动重试失败 step](checklist/chat.md#c98) | 改造 |
| C99 | [失败请求记录完整 provider 响应体](checklist/providers.md#c99) | 改造 |
| C100 | [U+FFFD 替换字符与官方 Claude 行为对齐](checklist/providers.md#c100) | 待调研（低优先） |
| C101 | [README 图标按 launcher 安全区裁切](checklist/platform.md#c101) | 改造 |
| C102 | [工作区编辑器返回时恢复滚动并收起 IME](checklist/workspace.md#c102) | 改造 |
| C103 | [工作区写/编辑文件显示运行状态](checklist/workspace.md#c103) | 改造 |
| C104 | [工作区终端支持 IME 文本输入](checklist/workspace.md#c104) | 新增 |
| C105 | [工作区 Markdown 预览与源码切换](checklist/workspace.md#c105) | 新增 |
| C106 | [工作区编辑器未保存退出保护](checklist/workspace.md#c106) | 新增 |
| C107 | [B2 step 稳定标识与失败码](checklist/chat.md#c107) | 改造 |
| C108 | [C87 OCR producer 指纹失效](checklist/data.md#c108) | 改造 |
| C109 | [C87 OCR 文本编辑入口](checklist/data.md#c109) | 新增 |
| C110 | [C87 备份恢复保留手改 OCR](checklist/data.md#c110) | 改造 |
| C111 | [stdio MCP 服务器](checklist/workspace.md#c111) | 新增 |
| C120 | [MCP 工具失败重试元数据](checklist/workspace.md#c120) | 新增 |
| C121 | [聊天正文的 SVG 内联预览](checklist/chat.md#c121) | 新增 |
| C122 | [B2 标题与摘要的 step 级投影](checklist/chat.md#c122) | 改造 |
| C123 | [MCP 手动停止态跨进程](checklist/workspace.md#c123) | 改造 |
| C124 | [工作区 Markdown 编辑器的未保存标记与输入法恢复](checklist/workspace.md#c124) | 改造 |
| C125 | [终端传统输入与 IME 切换](checklist/workspace.md#c125) | 改造 |
| C126 | [stdio MCP stderr 日志](checklist/workspace.md#c126) | 新增 |
| C127 | [Gradle 模块目录分组](checklist/platform.md#c127) | 改造 |
| C128 | [信任用户安装的 CA 证书](checklist/platform.md#c128) | 新增 |
| C129 | [每日构建上传 Actions Artifacts](checklist/platform.md#c129) | 新增 |
| C130 | [相邻推理块重复显示为生成中](checklist/chat.md#c130) | 改造 |
| C131 | [定期保存失败的用户提示](checklist/chat.md#c131) | 新增 |
| C132 | [workspace SVG 预览的相对资源引用](checklist/workspace.md#c132) | 改造 |
| C133 | [按协议清除历史思考签名](checklist/providers.md#c133) | 新增 |
| C134 | [mark.html 离线渲染](checklist/chat.md#c134) | 改造 |
| C135 | [Web 正文 Mermaid](checklist/chat.md#c135) | 新增 |
| C136 | [Python 脚本 PEP 723 元数据](checklist/platform.md#c136) | 改造 |
| C137 | [测试连接弹窗不再被键盘关闭](checklist/providers.md#c137) | 上游移植 |
| C138 | [提供商图标补充](checklist/platform.md#c138) | 上游移植 |
| C139 | [请求体日志只在 debug 构建打印](checklist/platform.md#c139) | 上游移植 |
| C140 | [内置助手可删除](checklist/chat.md#c140) | 上游移植 |
| C141 | [消息概览标出压缩检查点](checklist/chat.md#c141) | 上游移植 |
| C142 | [message_node 复合索引](checklist/data.md#c142) | 上游移植 |
| C143 | [provider mock server](checklist/platform.md#c143) | 新增 |
| C144 | [安全模式清除超大设置](checklist/platform.md#c144) | 上游移植 |
| C145 | [上游 3.3.1 的模型名与导出修正](checklist/providers.md#c145) | 上游移植 |
| C146 | [安全模式导出与导入备份](checklist/platform.md#c146) | 上游移植 |
| C147 | [Markdown 导出可省略工具调用详情](checklist/chat.md#c147) | 新增 |
| C148 | [终端功能键双排布局](checklist/workspace.md#c148) | 改造 |
| C149 | [设置与备份文案打磨](checklist/platform.md#c149) | 改造 |
| C150 | [MCP 与 provider 文案打磨](checklist/platform.md#c150) | 改造 |
| C151 | [Web 文案打磨与主题/搜索审计](checklist/platform.md#c151) | 改造 |
| C152 | [聊天页文案打磨](checklist/chat.md#c152) | 改造 |
| C153 | [硬编码文案清理：Web Mermaid、聊天多选与 MCP OAuth](checklist/platform.md#c153) | 改造 |
| C154 | [conversation_search 按当前助手过滤](checklist/chat.md#c154) | 改造 |
| C155 | [中文标点与省略号统一](checklist/platform.md#c155) | 改造 |
| C156 | [月之暗面思考参数按模型分派](checklist/providers.md#c156) | 改造 |
| C157 | [移除模式注入与世界书](checklist/removals.md#c157) | 移除 |
| C158 | [导出备份选择具体工作区](checklist/data.md#c158) | 改造 |
| C159 | [清除赞助商广告文案与 Powered by](checklist/removals.md#c159) | 移除 |
| C160 | [相邻 user 合并下沉到协议转换层](checklist/providers.md#c160) | 改造 |
| C161 | [Vertex 服务账号支持 Interactions API](checklist/providers.md#c161) | 上游移植 |
| C162 | [悬浮球阴影缓存 OOM](checklist/chat.md#c162) | 上游移植 |
| C163 | [发送图片像素上限与 OOM 提示](checklist/providers.md#c163) | 上游移植 |
| C164 | [连接测试使用模型提供商重写](checklist/providers.md#c164) | 上游移植 |
| C165 | [Shell 工具 description 作为步骤标题](checklist/chat.md#c165) | 上游移植 |
| C166 | [通知设置忽略电池优化入口](checklist/platform.md#c166) | 上游移植 |
| C167 | [终端功能键长按连发](checklist/workspace.md#c167) | 改造 |
| C168 | [聊天文本选择覆盖](checklist/chat.md#c168) | 改造 |
| C169 | [图片长边上限对齐 8000](checklist/providers.md#c169) | 上游移植 |
| C170 | [Gemini XHIGH/MAX 映射](checklist/providers.md#c170) | 上游移植 |
| C171 | [分享与删除会话的草稿边界](checklist/chat.md#c171) | 改造 |
| C172 | [编辑态草稿持久化](checklist/chat.md#c172) | 改造 |
| C173 | [Gemini 原生工具 schema 改用 parametersJsonSchema](checklist/providers.md#c173) | 改造 |
| C174 | [Gemini 工具 schema 全量恢复](checklist/providers.md#c174) | 改造 |
| C175 | [Google 模型列表对缺字段的容错](checklist/providers.md#c175) | 上游移植 |
| C176 | [工作区文件浏览恢复滚动位置](checklist/workspace.md#c176) | 改造 |
| C177 | [Gemini XHIGH 默认跟随模型能力，可手动覆盖](checklist/providers.md#c177) | 改造 |
| C178 | [移除会频繁变化的占位符](checklist/chat.md#c178) | 改造 |
| C179 | [发布版不再输出对话内容日志](checklist/providers.md#c179) | 上游移植 |
| C180 | [修复落单代理字符导致会话打不开](checklist/data.md#c180) | 上游移植 |
| C181 | [修复音量键翻页失效](checklist/chat.md#c181) | 上游移植 |
| C182 | [修复助手页文本选择手柄浮层](checklist/chat.md#c182) | 上游移植 |
| C183 | [修复百灵误匹配并新增 Thinking Machines 图标](checklist/providers.md#c183) | 上游移植 |
| C184 | [新增 Kimi 搜索服务](checklist/providers.md#c184) | 上游移植 |
| C185 | [工作区文件元数据不被长路径挤掉](checklist/workspace.md#c185) | 修复 |
| C186 | [数据库损坏不删库与 FTS 索引重建](checklist/data.md#c186) | 上游移植 |
| C187 | [大段系统提示词切后台闪退修复](checklist/chat.md#c187) | 上游移植 |
| C188 | [大段 Custom JS 与 JSON body 编辑修复](checklist/providers.md#c188) | 上游移植 |
| C189 | [翻译目标语言改用英文语言名](checklist/providers.md#c189) | 上游移植 |
| C190 | [Codex 客户端版本升到 0.177.4](checklist/providers.md#c190) | 上游移植 |
| C191 | [升级 proot 并修复 /tmp 粘滞位](checklist/workspace.md#c191) | 上游移植 |
| C192 | [月日日期按语言骨架显示](checklist/chat.md#c192) | 上游移植 |
| C193 | [工作区文件页新建文件夹与多选导入](checklist/workspace.md#c193) | 上游移植 |
| C194 | [MIMO 默认余额查询](checklist/providers.md#c194) | 上游移植 |
| C195 | [TalkBack 英文标签本地化](checklist/chat.md#c195) | 上游移植 |
| C196 | [重试记录可关闭](checklist/chat.md#c196) | 修复 |
| C197 | [通知栏小图标水平镜像](checklist/platform.md#c197) | 改造 |
| C198 | [WebView 渲染进程崩溃不闪退](checklist/chat.md#c198) | 上游移植 |
| C199 | [切换界面时键盘残留](checklist/chat.md#c199) | 上游移植 |
| C200 | [逗号小数点语言的数值设置](checklist/providers.md#c200) | 上游移植 |
| C201 | [块级公式可选中复制与 bettertext 升级](checklist/chat.md#c201) | 上游移植 |
| C202 | [skill-creator 只写本地工作区技能](checklist/chat.md#c202) | 上游移植 |
| C203 | [长对话请求体与消息保存内存优化](checklist/chat.md#c203) | 上游移植 |
| C204 | [OpenRouter 余额核实 429 窄重试](checklist/providers.md#c204) | 上游移植 |
| C205 | [MCP OAuth 地址变化清理与授权中止](checklist/workspace.md#c205) | 上游移植 |
| C206 | [Diff 视图 VS Code 风格行号与自动换行](checklist/chat.md#c206) | 新增 |
| C207 | [记忆导出与导入](checklist/data.md#c207) | 上游移植 |
| C208 | [DeepSeek 置顶](checklist/providers.md#c208) | 上游移植 |
| C209 | [提供商列表按类别筛选](checklist/providers.md#c209) | 上游移植 |
| C210 | [MCP 标题改为连接器](checklist/platform.md#c210) | 上游移植 |
| C211 | [新增 AnySearch 搜索服务](checklist/providers.md#c211) | 上游移植 |
| C212 | [工作区路径规范化与免审批边界修复](checklist/workspace.md#c212) | 修复 |
| C213 | [工作区预览 WebView 虚拟域名拦截与文件访问收敛](checklist/workspace.md#c213) | 修复 |
| C214 | [Web 文件路由目录白名单与移除全通 CORS](checklist/platform.md#c214) | 修复 |
| C215 | [官方兼容导出过滤 Kimi 搜索配置](checklist/data.md#c215) | 修复 |
| C216 | [中断生成按消息 ID 结算 step 与半截工具边界](checklist/chat.md#c216) | 修复 |
| C217 | [Claude 跳过无签名 thinking 块与空尾 step 投影修复](checklist/providers.md#c217) | 修复 |
| C218 | [结构性编辑原子校验非生成态](checklist/chat.md#c218) | 修复 |
| C219 | [stopGeneration 经 withSession 释放未加载会话](checklist/chat.md#c219) | 修复 |
| C220 | [重试 step 0 首包前失败回滚原失败消息](checklist/chat.md#c220) | 修复 |
| C221 | [CI 补齐全部 14 个模块单测与 web-ui 检查](checklist/platform.md#c221) | 改造 |
| C222 | [PRoot 长期进程优雅终止向根进程发 SIGTERM](checklist/workspace.md#c222) | 修复 |
| C223 | [MCP 取消与关闭清理切入 NonCancellable](checklist/workspace.md#c223) | 修复 |
| C224 | [OAuth 回环回调服务器回滚与关闭切入 NonCancellable](checklist/workspace.md#c224) | 修复 |
| C225 | [MCP OAuth 重授权预存元数据不触发重连覆写 Authorizing](checklist/workspace.md#c225) | 修复 |
| C226 | [备份页切标签保活、SAF 启动异常释放锁与清理 IO 移出主线程](checklist/data.md#c226) | 修复 |
| C227 | [WebDAV 备份上传失败或取消时清理临时压缩包](checklist/data.md#c227) | 修复 |
| C228 | [自家历史版本 v33/v34 备份跨包名外来附件路径探测与转换](checklist/data.md#c228) | 修复 |
| C229 | [删除工作区或重装 Rootfs 前先停止绑定 stdio MCP Server 并补删除提示](checklist/workspace.md#c229) | 修复 |
| C230 | [工作区启动 tmp 清理与 MCP 初始化保序，并跳过活跃进程工作区](checklist/workspace.md#c230) | 修复 |
| C231 | [开放并行工具调用协议开关与单轮最大步数设置（默认不限）](checklist/chat.md#c231) | 新增 |
| C232 | [会话与工作区路径快速导航（顶栏直达绑定目录、工具卡片/编辑列表一键打开文件与目录）](checklist/workspace.md#c232) | 新增 |
| C233 | [四语 UI 文案清理、术语标点统一与硬编码收口](checklist/platform.md#c233) | 改造 |
| C234 | [工作区 Markdown 预览对齐聊天渲染并支持相对图片解析](checklist/workspace.md#c234) | 改造 |
| C235 | [工作区文本编辑器可选行号栏（显示设置统一开关，默认开启）](checklist/workspace.md#c235) | 新增 |

C112 至 C119 是 C111 历史阶段的保留段，不再用作顶层编号；下一个新项从 C236 起。

## 明细

明细按领域分文件，文件内按编号顺序排列；每个顶层编号小节前有 `<a id="cN"></a>` 锚点，索引直接跳到对应小节。具体编号归属以上方索引表为唯一真源。

| 文件 | 领域 | 范围 |
| --- | --- | --- |
| [removals.md](checklist/removals.md) | 移除与清理 | 相对上游移除的功能、推广与冗余代码 |
| [data.md](checklist/data.md) | 数据、备份与附件 | 数据库、备份导入/导出、附件去重、OCR 派生与记忆迁移 |
| [chat.md](checklist/chat.md) | 聊天、上下文与渲染 | 聊天界面、Markdown/SVG/Diff 渲染、上下文压缩、草稿队列、step 生成与重试 |
| [providers.md](checklist/providers.md) | 模型、协议、提供商与搜索 | 提供商与模型列表、协议适配、缓存断点、思考签名、搜索服务与请求日志 |
| [platform.md](checklist/platform.md) | 平台、构建与品牌 | 包名品牌、图标文案、构建 CI、Web 服务、安全模式与系统集成 |
| [workspace.md](checklist/workspace.md) | 工作区与 MCP | 本地/SSH 工作区、终端、编辑器、预览安全与 MCP（含 stdio 与 OAuth） |
