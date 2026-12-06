# 北航活动通

Android 课程作业第四题。Java + XML + Fragment + SQLite，八个 Gradle 模块，一个 APK。当前包含活动时间轴、管理员维护、报名、收藏提醒、兴趣推荐、签到反馈、活动摘要，以及本机账号注册和登录。

## 安装与使用

在 Android Studio 打开项目根目录，选择 `app` 运行；或安装构建生成的 `app/build/outputs/apk/debug/app-debug.apk`。最低支持 Android API24。访客可以浏览活动。点击首页右上角「登录」，再选择登录或注册。

- 注册填写账号、昵称、密码和确认密码。账号为4–24位，以英文字母开头，仅含字母、数字、下划线；密码为8–64位，包含字母和数字；昵称为1–24字。
- 新注册账号统一为学生，注册成功后自动登录。已登录状态在重启后保留，点击「退出登录」可以换账号。
- 预置后端地址的安装包使用服务端账号与活动库。收藏、提醒和个人摘要保存在本机。
- 下列三个账号只用于未预置后端地址的本地开发包。

| 账号 | 密码 | 身份 |
| --- | --- | --- |
| `admin` | `Admin123!` | 管理员 |
| `student_a` | `Student123!` | 学生甲 |
| `student_b` | `Student123!` | 学生乙 |

管理员可以新增、编辑、取消活动。学生可以报名/取消报名、收藏、设置提醒、选择兴趣、签到反馈、生成和保存活动摘要。公开注册不提供管理员角色选项。

首次建库录入三条标注「课程作业演示数据」的活动，分别安排在 2026 年 12 月 19、20、21 日，北京时间 14:00–16:00，报名于当天 13:00 截止。活动过期后，管理员可录入新的活动。已有数据库保留原记录。

## 主要流程

1. **活动展示**：首页按北京时间分组展示时间轴，可搜索和按分类筛选；详情显示来源、时间、地点及报名状态。
2. **报名**：详情页按当前状态显示报名、取消报名或签到；查看有效人数、剩余名额；重复报名、满额、截止和已开始等状态在业务层校验。
3. **收藏提醒**：详情页可收藏活动，点击「设置提醒」选择提前5/15/30/60分钟。请按页面提示允许通知及精确闹钟权限，权限拒绝时显示未生效状态。退出账号暂停该账号的系统提醒，登录后重新同步；活动改期/取消会联动提醒。
4. **推荐**：学生选择兴趣分类后，推荐符合兴趣且仍可报名的活动，并说明推荐原因。
5. **签到反馈**：先报名，在活动开始至结束之间签到；签到后提交1–5分评分及简短反馈，结束后仍可修改反馈。
6. **活动摘要**：在详情底部「我的活动摘要」输入或粘贴笔记，也可拍照或从相册选图识别文字。生成后浏览摘要，需要调整时点「编辑摘要」。笔记与摘要仅本人可见。

数据库当前为 **v4**。v1→v2新增签到反馈，v2→v3新增活动笔记，v3→v4新增账号凭据；所有版本均保留原有业务记录。升级到v4后，旧的免密码身份会退出，请使用上表账号重新登录；原报名、收藏、提醒和笔记继续属于原用户。

## 活动联网与签到

联网包沿用原来的活动首页、登录、报名和管理页面。活动、报名、签到和反馈使用同一个服务端。已有单机活动的设备，可由管理员在「管理 → 导入本机活动」发布本机未取消的活动。导入会跳过已有活动，单机报名和个人记录保留在原数据库。

服务端用 Python 3.10 或更新版本运行。开发时可用以下命令在本机启动独立测试服务：

```powershell
python server/campus_server.py --create-admin campus_admin
python server/campus_server.py --host 127.0.0.1 --port 8765
```

正式联网包在打包时使用 `-PcampusServerUrl=https://113.44.166.122/campus-events` 指定 HTTPS 地址。

1. 管理员从首页登录，在「管理」发布或导入活动。学生注册后可在同一个活动首页刷新并报名。
2. 活动开始后，学生在详情页点「活动签到」，选择拍照或 NFC。管理员打开同一活动的「管理活动签到」，查看照片后选择通过或驳回。
3. NFC 演示使用两台带 NFC 的安卓手机，管理员手机须支持 HCE。管理员开启签到台后，学生点「NFC 签到」并靠近管理员手机。凭证最长有效 90 秒，服务端验证后写入同一活动的签到记录。

本地 HTTP 集成测试：

```powershell
python -B -m unittest server.test_campus_server -v
```

## 构建环境

项目固定 Gradle9.6.0、AGP9.5.1，构建使用完整JDK25，compileSdk/targetSdk为37，Java源码级别11。通过 Android Studio SDK Manager 安装 API37 平台、Build-Tools36.0.0、Platform-Tools。`local.properties` 保存本机SDK路径，不提交Git。

Windows PowerShell（先将JAVA_HOME设为实际的完整JDK25目录）：

```powershell
$env:JAVA_HOME = '<本机完整JDK25安装目录>'
$env:Path = "$env:JAVA_HOME/bin;$env:Path"
.\gradlew.bat :app:assembleDebug :app:verifyFeatureIntegration
```

Debug APK：`app/build/outputs/apk/debug/app-debug.apk`。有adb时可执行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。同签名覆盖安装保留数据，卸载会删除本机账号及业务记录。

```powershell
.\gradlew.bat :core:platform:testDebugUnitTest :feature:browse:testDebugUnitTest :feature:engagement:testDebugUnitTest :feature:summary:testDebugUnitTest
.\gradlew.bat :app:lintDebug
python tools/check_architecture.py
python tools/check_account_schema.py
python tools/check_registration_schema.py
python tools/check_summary_schema.py
```

连接模拟器/手机后运行：

```powershell
.\gradlew.bat :core:platform:connectedDebugAndroidTest :feature:event:connectedDebugAndroidTest :feature:registration:connectedDebugAndroidTest :feature:engagement:connectedDebugAndroidTest :feature:summary:connectedDebugAndroidTest :app:connectedDebugAndroidTest
```

设备测试使用独立测试库或只清理自己创建的数据。编译测试APK不等于在设备执行了测试；本次与历史验证环境和结果在各交接文档中分别记录。

Release默认没有团队正式签名，最终签名安装包和流程录屏由团队验收后整合。

## 代码与说明

| 模块 | 职责 |
| --- | --- |
| app | 主界面、登录注册页面、导航与装配 |
| core/contracts | 纯Java接口和数据对象 |
| core/platform | 账号与会话、SQLite、串行事务、失效通知和副作用队列 |
| feature/event | 活动管理 |
| feature/browse | 时间轴、筛选、来源、兴趣推荐 |
| feature/registration | 报名、人数、签到反馈 |
| feature/engagement | 收藏、系统提醒与恢复 |
| feature/summary | 笔记导入、本地摘要与保存 |

- [账号注册与登录说明](docs/auth-handoff.md)
- [活动摘要说明](docs/summary-handoff.md)
- [统一约定](docs/协作开发统一约定.md)、[接口说明](docs/interface-design.md)、[数据字典](docs/data-dictionary.md)
- [A历史交付](docs/A交付验收.md)、[B交接](docs/B-handoff.md)、[C交接](docs/C-handoff.md)、[D交接](docs/D-handoff.md)

历史交接文档中的预置身份切换、模块待接入和旧版本信息保留当时记录，当前运行方式以本README和后续功能说明为准。
