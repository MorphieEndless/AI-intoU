# AI-intoU v0.20.0 架构维护笔记

基线为 `v0.20.0`（`cc4f1db`），另核对了 #35（`ed95509`）和 #33（`b7eebe1`）的增量。本文记录判断依据和可复核的验收条件。后续排期与进度统一放在[路线图](ROADMAP.md)。

## 合并前必须处理

### 1. 先合 #35 时，在 #33 合入前收拢迁移分支

**单独合入 #35 不会触发这次分叉。** 两个 PR 的迁移都直接继承 `0003_invites`。按上述快照一起合入，Alembic 会得到两个 head。

| PR | 迁移 | 变更 |
| --- | --- | --- |
| #35 | `0004_chatgpt` | 新增 `chatgpt_grants` 表 |
| #33 | `0004_recovery` | 为 `users` 增加 `session_version` 等恢复与会话字段 |

[启动流程](../server/app/infra/legacy_migration.py)会调用[数据库升级逻辑](../server/app/db.py)，后者使用`head` 指定唯一升级目标。出现两个 head 后，启动时无法确定升级目标。关闭 OAuth 也不会改变迁移图。

1. 将含 #35 的 `main` 同步到 #33，在整合后的代码上检查 `alembic heads`。
2. 如果仍是上面两个 head，保留已有 revision ID，新增一条合并迁移，令 `down_revision = ("0004_chatgpt", "0004_recovery")`。只改文件名或编号无法合并两条依赖链。
3. 在隔离测试库中分别从空库、`0003_invites`、`0004_chatgpt`、`0004_recovery` 四种状态升级。确认 `alembic heads` 只列出一个目标，四个库的 `alembic current` 均到达该目标。

**验收**　两侧新增的表和字段都存在，原有用户及授权数据保留。重复启动不重复建表或加列，OAuth 授权和账户恢复各跑一次回归。

## 优先修正的行为

### 2. 第一页的 ETag 无法验证整份波形列表

[服务端](../server/server/pattern_routes.py)按查询参数、当前页内容和总数生成 ETag。[Android 的 PatternLibraryRepository](../android/app/src/main/java/com/yingti/app/patterns/PatternLibraryRepository.kt)加载更多时拼接多页，却保留第一页的 ETag。刷新收到 304 时只更新时间，后续页的旧数据可能继续显示。

**复核方法**　让默认列表共显示 60 条波形（含内置示例），按每页 30 条读取，分别保留两页的 ETag。从另一客户端只切换第 41 条的收藏状态，保持总数和排序不变。带各自旧 ETag 重查时，第一页应返回 304，第二页应返回 200。该响应组合已用内存数据和实际路由函数复核，客户端表现由代码推断，尚未实机验证。

**建议与验收**　最小改法是让第一页 ETag 只对应第一页快照，刷新时让未验证的后续页失效，包括旧磁盘缓存。若要保留滚动位置，可按页校验。为[客户端测试](../android/app/src/test/java/com/yingti/app/patterns/PatternLibraryRepositoryTest.kt)补上上述场景，刷新后第 41 条应更新或等待重载，不能继续作为最新数据展示。保留相同请求合并和调用方取消时的既有行为。

性能另行评估。当前路由在判定 304 前已读取列表、筛选并序列化当前页。304 节省响应流量，数据库和 CPU 开销仍需单独测量。

### 3. 作业手册中的旧任务会误导新贡献者

此基线的[作业手册](AGENT-WORKFLOW.md)仍将 #15 和 v0.17.0 标为当前状态，把 v0.18.0 列为下一步，交接模板还会引导读者执行旧任务。

**建议与验收**　手册保留稳定的命令和检查步骤。开工时核对目标分支、提交和发布标签，从路线图和对应 PR 确认任务。按模板走一次，新贡献者应能找到实际基线和当前任务，无需在多份文档中核对版本进度。

## 下次改到相关模块时处理

### 4. Android 入口承担了多组独立职责

[MainActivity](../android/app/src/main/java/com/yingti/app/MainActivity.kt)同时协调登录与连接、权限、悬浮窗、主题和页面导航。抽查 8 个涉及 Android 主代码的合并 PR，其中 #17、#18、#20、#25、#31、#32 都改了这个文件，#19、#23 没有。这说明改动集中，不能据此断定已经发生合并冲突。

**建议与验收**　下次改连接流程时，先把连接状态与服务启动决策移到可测试的单元，保留 Activity 的系统权限回调。覆盖登录、退出、拒绝权限、切换页面和重建页面，确认不会重复启动服务或重复弹窗。

### 5. 波形库初始化有两个入口

[兼容模块](../server/server/pattern_store.py)在导入时实例化 [PatternStore](../server/app/domain/patterns.py)，构造函数会建表并导入旧 JSON。[迁移 0002](../server/alembic/versions/0002_waveform_library.py)也负责建表。即使有存在性检查，导入模块仍可能在迁移前改写数据库。

**建议与验收**　让服务启动和 CLI 共用显式初始化流程，先跑迁移，再执行幂等的旧数据导入。保留兼容模块的调用接口。验证仅导入模块不写库、空库能启动、旧数据只导入一次，删除的波形不会在重启后重新出现。

## 保留边界，等实际需求出现再扩展

### 6. 多手机数据模型与单活会话

[产品决策 D3](redesign/01-product.md)预留一对多，[会话注册表](../server/app/infra/session_registry.py)仍按用户维护一个活跃连接。手机中继会话和同一手机上的多个蓝牙设备配置是两类需求。

**扩展条件**　出现同一账户多部手机同时在线、需要指定命令目标的需求后，再设计路由和所有权规则。当前保留数据模型及[会话回归测试](../server/tests/test_session_ownership.py)，确保旧连接退出时不能注销或修改新连接。

### 7. 设备输出接口与具体协议

[ToyOutput](../android/app/src/main/java/com/yingti/app/ble/ToyOutput.kt)提供了可替换的测试边界。[CommandDispatcher](../android/app/src/main/java/com/yingti/app/relay/CommandDispatcher.kt)中仍有具体型号、协议和档位映射，[BleController](../android/app/src/main/java/com/yingti/app/ble/BleController.kt)也依赖具体协议。

**扩展条件**　第二种正式支持的设备出现时，用两种设备的真实差异决定哪些能力和档位映射需要下沉到适配器。验收时，同一条业务命令可以通过两套映射测试，分发层无需新增型号分支。现阶段保留接口即可。
