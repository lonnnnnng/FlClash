# 上游同步第一组：网络默认值与协议边界

日期：2026-11-29。产品起点为 Kotlin `cc302b02c9c0f88e180e3e4dcd0a6f3df8b33307`、核心 `d4877e3e734ecbaa49f6d40ff70f150fb593956b`。

本组按用户确认的顺序先处理两项“优先修复”。后续服务检测、性能与诊断增强仍列待办；没有把 Flutter 提交 merge/cherry-pick 到 Kotlin，也没有直接同步官方 Mihomo。只参考 `chen08209/FlClash` 固定 `deba70d80d2af509171f9c6465de9d14719f0399`，以及唯一内核上游 `chen08209/Clash.Meta:FlClash` 固定 `fea29264f541cba170bb8b7dda84697aa1dbcc3b` 中的指定修复。

## 来源与实现

| 项目 | 原始修复来源 | 本次落地 |
| --- | --- | --- |
| 系统HTTP代理绕过 | Flutter [`80cc61b0`](https://github.com/chen08209/FlClash/commit/80cc61b01ad969e9caa0f63f085c1461818e35e0) | `NetworkSettings.validated()` 精确把 `172.2*` 展开为 `172.20.*`～`172.29.*`，默认列表同改。保留用户其他条目及原有去重行为；TUN CIDR不变。 |
| NCSI域名 | 同上；核心 [`1d92711a`](https://github.com/chen08209/Clash.Meta/commit/1d92711ab65775466f887da0fce8b73debb1f5b2) | UI与核心新默认使用 `msftncsi`；已存全局／Profile覆盖在JSON读写处只纠正两个精确旧值，保留null、空列表、其他项和其他列表原义。 |
| SOCKS长度 | [`6780eeeb`](https://github.com/chen08209/Clash.Meta/commit/6780eeeb27c7eda5e79a6310a4f7f91ba7cb725d) | `parseSocksAddr` 先将长度字节转int再计算域名结束和端口偏移；带入上游0～255长度及FQDN测试。 |
| CONNECT首包 | [`69c16319`](https://github.com/chen08209/Clash.Meta/commit/69c16319b12d10ec1ed05eefca3a482357f5ffbb) | 握手与返回连接共用bufio.Reader，保留响应头后已预读的业务字节。无公共连接类型或依赖升级。 |
| SSH写失败 | [`ca8d7c41`](https://github.com/chen08209/Clash.Meta/commit/ca8d7c41bf620dbe41c8d221f35dc5435216def5) | 包装底层Write，出错立即关闭连接，使Wait退出并释放缓存客户端。保留原返回值、原预检文件读取与既有清理锁。 |
| age空key | [`c3bdf779`](https://github.com/chen08209/Clash.Meta/commit/c3bdf7798af43ea721fd920362894c4b48f463c8) | Provider传入精确空字符串时继续尝试其他／全局key；无效非空key仍拒绝，明文保持原样。 |

网络列表旧上限为128；一个旧通配符展开会净增9项，因此本次上限调整为137并同步中文／英文提示，避免原先有效的满列表纠正后无法再保存。上限仍有界，不截断或删除用户条目。应用设置归档沿用既有结构，仅使用规范化结果编码，避免导出又带回旧默认；没有增加备份功能或数据库迁移。

网络系统代理绕过与订阅下载HTTP域名白名单是不同机制。本次保留原系统代理用户条目，不恢复已删除的下载白名单，不读取或重写订阅正文、真实配置与密钥。

## 红灯证据与回归边界

在改动内核生产源码之前，先用相同新增回归运行产品基线：

- SOCKS长度253端口错误，254切片越界panic；上游测试保留所有0～255长度。
- CONNECT响应头与业务数据同次底层读取：19字节首包丢失为0；8400字节包只剩4343字节。分次到达与HTTP错误码正反例同时保留。
- age有有效全局key、Provider空key时仍报 `no identities found`。
- NCSI正确域名缺失，拼错域名仍在默认列表。
- 真实本地SSH握手后注入底层写失败，旧实现 `SendRequest` 与共享客户端Wait挂起。第一轮直接调用未被测试超时包住，保留SIGQUIT线程栈；收紧为一秒等待并主动关闭fixture收尾后，相同原实现明确红灯。修复后同测试继续验证旧缓存释放与第二次SSH握手成功，不只是包装器单测。

红灯日志在外层 `acceptance-artifacts/upstream-fixes-20261129/`；fixture仅使用临时生成的测试密钥，不输出密钥正文。新age全局key用例不并行，复制旧切片并在cleanup恢复，避免全局setter重用底层数组污染其他测试。

本轮验证结果与APK哈希统一写入 [`acceptance/upstream-priority-fixes-20261129.json`](acceptance/upstream-priority-fixes-20261129.json)。Redmi Note 8 Pro/API36独立包新增真实SharedPreferences回读／写入／新Store回读、137项满容量、Android ProxyInfo、DNS null／空列表／用户条目保持及精确原键恢复，1/1通过（0.048秒），配置库保持空／未选择、核心STOPPED。安装的App/Test SHA与构建一致，两包已清理。协议实网与Android核心/VPN真实流量仍未新验，不能由JVM／macOS或此存储用例替代。

核心提交 `a21457eee86c81e891f2cd25419971833efa66d2` 已推送自有fork的 `kclash-fixes` 并回读确认；主仓固定该gitlink。本组已按用户指示提交代码，不发版，公开版本保持0.1.23。

## 本地补丁保护与后续顺序

本批只修改内核5个生产文件，未改两层go.mod/go.sum；`ParseReadOnly`、`GeoProgressHook`、Geo有限重试、控制器监听所有权、双栈／VLESS诊断和网络重置等本地增强保留。以后只有上游等价实现且本组回归通过才可撤销这些局部适配；来源与编号见[源码缺陷台账](upstream-source-defects.md)。

下一组依次推进：

1. 服务检测失败1／2／5分钟退避、复查保留原结果，以及服务实际出口IP。
2. 代理列表按节点保持身份、整组展开；通知空闲减少Core读取；目标页加载及覆盖页绘制减负。性能收益需同设备同场景测量。
3. 失败／关闭请求事件、命中规则序号、可靠DNS关联，保留网络活动四Tab入口。

bootstrap旧恢复意图覆盖手动停止仍是待定向复现的候选，不因本组协议回归通过而记为已修。完整视觉／连续转场、菜单discarded/GPU/fence归因仍PARTIAL，玻璃默认关闭；主题、语言、更新检查保持当前实现。

## 提交前核验

两项独立源码审查未发现阻断；提交前核心7包race复跑35个顶层＋300个子场景全部通过。此前939项JVM、父模块race、Debug／Release-R8与双Lint的生产源码／APK哈希一致，新增真机用例另以Motion/Test及Motion Lint通过。原全量回归中的旧Flutter文件依赖失败保持留档。
