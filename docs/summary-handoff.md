# 活动摘要交付说明

对应选做要求「从用户上传的笔记或照片文字生成可编辑摘要」。支持输入、粘贴、拍照或从相册选图识别文字。

## 使用流程

1. 选择学生甲或学生乙，打开任意活动详情，滚动到底部「我的活动摘要」。
2. 输入或粘贴笔记。点击「拍照识别」或「从相册选图」也可在本机识别中英文，文字追加到笔记末尾供校对。取消或失败保留原草稿。
3. 点击「生成摘要」，本地从笔记中选择重点原句，最多5句/600字，按原顺序显示。点击「编辑摘要」调整内容，最多2000字，再点「完成编辑」查看结果。
4. 点击「保存摘要」同时保存笔记和摘要。按「返回笔记」可以继续查看原笔记。返回重进、旋转或重启后，已保存内容可继续查看和修改。
5. 「重新加载已保存内容」在存在修改时要求确认，避免覆盖草稿。切换学生后清除旧身份草稿，再读取新身份内容。管理员/访客仅显示使用条件提示。

示例笔记：

> 本次活动学习Android本地存储。讲师演示了SQLite事务的使用。事务可以保证报名记录与人数统计一致。分组练习中，我们实现了活动报名和取消操作。课后需要补充重复报名和名额不足的测试。

摘要在本机生成，从原笔记中提取重点语句。笔记上限20000字，保存后可直接从本地数据库读取文字。

## 接入与数据

- 新增 `feature/summary`，仅依赖 contracts/platform，不依赖其他 feature 或 app。
- `ActivitySummaryApi.get/generate/save` 通过平台串行异步队列执行，身份取自当前会话。生成不自动保存，保存使用 expectedVersion 防止旧页面覆盖新内容。
- `SummaryUiEntry` 在应用装配根注册第四个详情面板 SUMMARY，以及 SummaryFragment 恢复工厂。详情宿主沿用整页滚动。
- `event_notes` 以 `(userId,eventId)` 为主键，存原始笔记、可编辑摘要、版本与更新时间。数据仅当前学生可读写，不要求报名或签到；取消活动保留历史笔记。
- 数据库版本2→3仅建新表，1→3按1→2→3迁移，保留既有活动、报名、签到、收藏、提醒与会话。所有既有所有者显式接受2→3无变更迁移。
- ViewModel 保存草稿、当前编辑步骤和写入状态，恢复时核对身份。SESSION 事件取消旧回调交付并清空草稿，识别结果也会核对身份及请求序号。

## 验证

无需设备的检查：

```powershell
python tools/check_architecture.py
python tools/check_registration_schema.py
python tools/check_summary_schema.py
.\gradlew.bat :feature:summary:testDebugUnitTest :feature:summary:lintDebug
.\gradlew.bat :app:assembleDebug :app:verifyFeatureIntegration
```

JVM 测试覆盖摘要提取和识别文本排版。SQLite 脚本覆盖摘要约束与既有业务数据保留。设备测试 `SummaryRegressionTest` 覆盖保存后数据库关闭重开、角色与学生隔离、旧版本/非法输入拒绝、v1/v2 升级。`SummaryViewModelTest` 验证身份切换和草稿恢复，`SummaryIntegrationTest` 验证笔记、预览、编辑状态切换，以及保存和旋转恢复。

```powershell
.\gradlew.bat :feature:summary:connectedDebugAndroidTest
.\gradlew.bat :app:connectedDebugAndroidTest
```

设备验收还应手动验证拍照和选图的取消操作、断网识别中文照片、识别旋转照片、无文字图片的提示，以及识别结果追加后生成和保存摘要。具体已运行结果以交付消息为准。

## 本次构建环境

为完成编译验证，在被忽略的 `tmp/android-sdk` 中从 Google 官方下载并校验 API37.0 与 Build-Tools36.0.0。现有 JDK25 是 VS Code 的精简运行环境，缺少 jlink，因此临时 Gradle init 脚本将 JavaCompile 指向本机完整 JDK26，源码级别仍为11；本次验证命令还临时使用 `-Pandroid.builtInKotlin=false`（项目生产代码全部为 Java），避免额外 Kotlin 编译器下载。仓库固定的 JDK/SDK/Gradle 版本配置未修改。团队使用完整 JDK25 和已配置的 SDK 时，仍按上面的标准命令构建。

调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。
