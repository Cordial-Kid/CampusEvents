# 账号注册与登录交付

日期2026-12-03。将首页的免密码身份选择替换为本机账号注册、登录与退出，保留访客浏览和原有业务数据。本次没有接入服务端；本机账号不跨设备同步。

## 使用方式

首页「注册账号」输入账号、昵称、密码和确认密码。账号4–24位，英文字母开头，只能含字母、数字和下划线，不区分大小写；昵称1–24字；密码8–64位且包含字母和数字，密码区分大小写且不裁剪首尾空格。注册成功自动登录，角色固定为学生。退出后可用账号和密码重新登录；重启保留当前会话。

演示账号：管理员 `admin / Admin123!`；学生甲 `student_a / Student123!`；学生乙 `student_b / Student123!`。管理员角色只由预置数据提供，公共注册入口不能创建管理员。

## 实现

- `SessionApi.register(username, displayName, password)`、`login(username, password)`、`logout()` 返回异步SessionSnapshot；`current()`不变。旧 `listDemoUsers/switchDemoUser` 标记废弃，调用返回FORBIDDEN，不能绕过密码登录。
- `AccountRules` 校验输入；`AccountStore` 在同一个平台串行事务中创建users与accounts；重复账号返回USERNAME_TAKEN，数据库大小写不敏感唯一约束兜底。验证失败整笔回滚。
- 账号不存在或密码错误统一返回INVALID_CREDENTIALS，不改变原会话。PBKDF2WithHmacSHA1使用600000轮、16字节随机盐、256位派生值，并使用常量时间比较；此算法兼容最低API24。密码原文不写入数据库、日志、偏好设置或Activity实例状态。
- 登录、注册和退出统一更新app_session与epoch，登记SESSION失效通知及提醒重同步。旧身份排队写入和旧回调沿用平台epoch检查。退出登录暂停旧账号的系统提醒，重新登录恢复有效待提醒。
- `AuthActivity/AuthViewModel` 提供登录和注册页面；写入期间防重复提交，ViewModel跨旋转保留进行中的操作。密码输入框不保存实例状态；旋转后若操作失败需重新输入密码。普通返回不保存密码。
- `MainActivity` 显示昵称与角色，游客有登录/注册按钮，登录后有退出按钮。各功能的未登录提示改为登录账号。
- 旧集成测试改为通过真实账号密码登录；测试恢复先前会话的SQL仅存在于androidTest，不进入生产包。

## 数据迁移

数据库版本4。新增platform所有的accounts表：userId主键并外键关联users，username大小写不敏感唯一，passwordHash保存带算法/轮数/盐的哈希编码。业务表结构不变。

3→4保留全部用户ID及活动、报名、签到、收藏、提醒、笔记，为原预置用户建立上述账号凭据，清除旧的免密码会话并递增epoch。用户重新登录后可以看到原来的个人数据。1/2版本仍按相邻升级链进入4。每个既有表所有者显式接受3→4无表变更迁移。新安装建齐全部表及演示账号，初始化不覆盖已有账号。

## 验证和复现

```powershell
.\gradlew.bat :core:platform:testDebugUnitTest :app:assembleDebug :app:verifyFeatureIntegration :app:lintDebug
python tools/check_account_schema.py
python tools/check_architecture.py
```

新增JVM测试6项：账号归一化、非法账号/密码/昵称、随机盐、正确/错误密码和损坏哈希。新增SQLite检查4项：账号大小写唯一、外键/一用户一账号、失败注册回滚、旧业务数据保留及旧会话退出。

新增 `AccountRegressionTest` 6项设备用例，覆盖真实注册登录与会话持久化、停用身份切换、重复账号、错误密码、队列epoch失效及v3升级。`AccountIntegrationTest` 覆盖真实页面的密码确认、注册自动登录、退出、错误密码及重新登录。原各模块回归已改为真实账号登录。

```powershell
.\gradlew.bat :core:platform:connectedDebugAndroidTest :app:connectedDebugAndroidTest
```

手动验收：新注册两个学生分别报名、收藏和保存摘要，确认数据互不混用；退出后不能写个人数据；管理员登录才显示管理入口；旋转/后台恢复不重复注册；旧v3包创建个人数据后同签名升级v4，重新登录后数据保留；拒绝通知权限时登录仍成功，提醒状态显示受阻。

本机验证使用与摘要交付相同的临时环境：Gradle由精简JDK25启动，临时init脚本让JavaCompile使用完整JDK26，源码级别仍为11；通过命令参数关闭纯Java项目不需要的内建Kotlin。仓库固定工具链版本未修改，团队正常使用完整JDK25和已配置SDK构建。设备测试的编译与实际执行分别记录，未连接设备时不宣称真机验收通过。

本次已运行：Debug APK、app与所有功能/平台测试APK、正式集成检查构建通过；新增账号JVM测试6项和原摘要JVM测试12项通过；账号SQLite检查4项、原报名检查6项、摘要检查4项通过；八模块边界检查通过；整应用Lint为0错误、20条既有类别警告。新增6项账号设备回归及账号UI集成测试完成编译，未连接设备，尚未执行。最新调试包为 `app/build/outputs/apk/debug/app-debug.apk`。
