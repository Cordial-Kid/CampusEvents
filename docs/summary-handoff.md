# 活动摘要交付说明

2026-12-02。对应选做要求「从用户上传的笔记或照片文字生成可编辑摘要」，本次实现文字笔记路径，提供输入/粘贴和 UTF-8 纯文本文件导入。照片 OCR 不在本次范围。

## 使用流程

1. 选择学生甲或学生乙，打开任意活动详情，滚动到底部「我的活动摘要」。
2. 输入笔记，或点击「导入文本笔记（TXT）」选择 UTF-8 文件。导入会提示替换当前笔记并清空当前摘要；取消或失败保留原草稿。
3. 点击「生成摘要」，本地从笔记中选择重点原句，最多5句/600字，按原顺序展示。可直接编辑生成结果，最多2000字。
4. 点击「保存笔记与摘要」。返回重进、旋转或重启后，已保存内容可继续查看和修改。
5. 「重新加载已保存内容」在存在修改时要求确认，避免覆盖草稿。切换学生后清除旧身份草稿，再读取新身份内容。管理员/访客仅显示使用条件提示。

示例笔记：

> 本次活动学习Android本地存储。讲师演示了SQLite事务的使用。事务可以保证报名记录与人数统计一致。分组练习中，我们实现了活动报名和取消操作。课后需要补充重复报名和名额不足的测试。

摘要是本地抽取式结果，保留原笔记中的语句，不调用远程大模型，不生成笔记以外的事实。用户仍可编辑为自己需要的内容。笔记上限20000字；导入校验编码、空白、二进制零字符和长度；文件只在导入时读取，文字保存到本地库，不依赖原文件后续访问权限。

## 接入与数据

- 新增 `feature/summary`，仅依赖 contracts/platform，不依赖其他 feature 或 app。
- `ActivitySummaryApi.get/generate/save` 通过平台串行异步队列执行，身份取自当前会话。生成不自动保存，保存使用 expectedVersion 防止旧页面覆盖新内容。
- `SummaryUiEntry` 在应用装配根注册第四个详情面板 SUMMARY，以及 SummaryFragment 恢复工厂。详情宿主沿用整页滚动。
- `event_notes` 以 `(userId,eventId)` 为主键，存原始笔记、可编辑摘要、版本与更新时间。数据仅当前学生可读写，不要求报名或签到；取消活动保留历史笔记。
- 数据库版本2→3仅建新表，1→3按1→2→3迁移，保留既有活动、报名、签到、收藏、提醒与会话。所有既有所有者显式接受2→3无变更迁移。
- 草稿和写入状态由 ViewModel 持有，旋转不会重复提交；实例状态保存草稿及所有者，恢复后先核对身份再展示。SESSION 事件取消旧回调交付并清空草稿，导入后台结果也核对身份及请求序号。

## 验证

无需设备的检查：

```powershell
python tools/check_architecture.py
python tools/check_registration_schema.py
python tools/check_summary_schema.py
.\gradlew.bat :feature:summary:testDebugUnitTest :feature:summary:lintDebug
.\gradlew.bat :app:assembleDebug :app:verifyFeatureIntegration
```

摘要/文件读取 JVM 测试12项；SQLite 摘要约束与现有业务数据保留脚本4项。设备测试 `SummaryRegressionTest` 覆盖保存后数据库关闭重开、角色与学生隔离、旧版本/非法输入拒绝、v1/v2 升级；`SummaryViewModelTest` 另有3项针对旧身份延迟回调、草稿恢复和旋转中保存的验证。应用 `SummaryIntegrationTest` 覆盖生成、编辑、保存、旋转草稿、Fragment 恢复和身份切换。宿主原集成测试已更新为四面板。

```powershell
.\gradlew.bat :feature:summary:connectedDebugAndroidTest
.\gradlew.bat :app:connectedDebugAndroidTest
```

设备验收还应手动验证：选择/取消文件、导入中文 UTF-8/BOM 文件、空文件/非UTF-8/超长文件拒绝、生成前后替换确认、旋转中保存、强制停止后重新查看、切换用户不显示他人内容。设备测试源码存在不代表已在设备执行，具体已运行结果以交付消息为准。

## 本次构建环境

为完成编译验证，在被忽略的 `tmp/android-sdk` 中从 Google 官方下载并校验 API37.0 与 Build-Tools36.0.0。现有 JDK25 是 VS Code 的精简运行环境，缺少 jlink，因此临时 Gradle init 脚本将 JavaCompile 指向本机完整 JDK26，源码级别仍为11；本次验证命令还临时使用 `-Pandroid.builtInKotlin=false`（项目生产代码全部为 Java），避免额外 Kotlin 编译器下载。仓库固定的 JDK/SDK/Gradle 版本配置未修改。团队使用完整 JDK25 和已配置的 SDK 时，仍按上面的标准命令构建。

本次已运行结果：Debug APK、app/summary 测试 APK 构建及集成检查通过；摘要 JVM 测试12项通过；摘要 SQLite 检查4项、原报名 SQLite 检查6项均通过；八模块边界检查和 `git diff --check` 通过；summary Lint 为 No issues found。当前没有可用的连接设备，7项 summary 设备测试及应用 UI 集成测试只完成编译，未执行；真机交互与视觉效果仍需设备验收。调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。
