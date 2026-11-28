# 上游源码缺陷与本地修复台账

本台账记录已确认的源码缺陷、固定来源、修复提交和验证证据。路线图记录进度，本台账用于以后同步 Flutter/Mihomo 时逐项判断补丁是否仍需保留；历史失败不随修复删除。尚未确定因果的现场单列调查，不标成已修源码缺陷。

初始缺陷对照来源：Flutter `chen08209/FlClash` 的 `7fd417fb9a9a277c6a9339a8ac87f907df7c25f7`；Mihomo `chen08209/Clash.Meta` 的 `c5062921054902b25215a6a933e72ccd714c9bfa`（`FlClash` 分支固定基线）。当前修复版核心由 `lonnnnnng/Clash.Meta` 的 `kclash-fixes` 分支保存，主仓库以 gitlink 固定实际修复提交，不随远端分支头自动漂移。

2026-11-10 已将旧 `lonnnnnng/mihomo` 的修复历史原样迁入新 fork，当前产品提交仍为 `464552e44ddf92affe5c41ee5a5d653a0e1e8daf`，包含上游 `FlClash` 的 `024245dc`。历史验收记录中的旧仓库地址保留，提交链接更新为新地址；见[迁移记录](mihomo-fork-migration.md)。

| 编号 | 缺陷 | 层级 | 状态 |
| --- | --- | --- | --- |
| KCORE-001 | TUN listener 返回前跳过保护，平台拒绝保护被忽略 | FlClash Go 适配层 | 已修，修复提交 `6ca697d118e124c133f6d7658676cb217c7d9a26` |
| KCORE-002 | 控制器异步重建的全局指针竞态和旧任务覆盖新请求 | Mihomo `hub/route` | 已修，核心提交 `f83e9b1032ed02831457d4da5a414e063e932694`；验证见下文 |
| KCORE-003 | TLS 控制器绑定后校验失败，监听器失去回收路径 | Mihomo `hub/route` | 已修，核心提交 `f83e9b1032ed02831457d4da5a414e063e932694`；验证见下文 |
| KCORE-004 | 宿主测速超时未传入自动健康检查，手动/后台期限可能分叉 | FlClash Go 适配层与 Mihomo Provider | 已修，核心提交 `852d3ad1`、`7038231e` 与 Kotlin setup 适配；完整 Redmi 实网复验待完成 |
| KCORE-005 | Android下载器强制Connection:close触发当前代理链响应尾段截断，取消限制后还需回收私有连接池 | Mihomo `component/http` | 已修，核心提交 `20bc0fc4`；旧网络根因未确认，后续恢复能力见KCORE-006 |
| KCORE-006 | Geo单次下载将TLS/网关/截断等瞬断直接结束为最终失败，缺少有界恢复 | Mihomo `component/updater` | 已修，核心提交 `464552e4`；恢复能力、Redmi当前网络多出口和正式更新闭环，旧网络因果与长期稳定性单列 |
| KCORE-007 | CA文件可读但无有效PEM时返回空信任池与nil错误 | Mihomo `component/ca` | 已修，核心`5fd3564f`；原始overlay红灯、Go正反例/race及Redmi同源有效/坏PEM通过 |
| KNET-001 | 系统HTTP代理绕过误含公网172.2*，NCSI默认域名拼写错误 | Kotlin网络默认／DNS覆盖与Mihomo默认 | 已修并随本组提交；JVM／Go回归与Redmi真实存储1/1通过，协议实网另列 |
| KCORE-012 | SOCKS域名长度在byte上计算，端口偏移溢出或切片panic | Mihomo `adapter/inbound` | 已移植上游`6780eeeb`并完成红绿／race；核心`a21457ee`已推送 |
| KCORE-013 | CONNECT握手reader预读的目标首包丢失 | Mihomo `adapter/outbound/http.go` | 已移植上游`69c16319`并完成红绿／race；核心`a21457ee`已推送 |
| KCORE-014 | SSH底层写失败未关读端，失效共享客户端无法释放 | Mihomo `adapter/outbound/ssh.go` | 已移植上游`ca8d7c41`，真实本地SSH故障注入／重连race通过；核心`a21457ee`已推送 |
| KCORE-015 | Provider空age key使有效全局key无法尝试 | Mihomo `component/age` | 已移植上游`c3bdf779`并完成正反例红绿／race；核心`a21457ee`已推送 |
| KUI-039 | CUSTOM投影仅看组成员，遗漏规则目标/Dialer节点 | Kotlin配置投影 | 已修并新增JVM回归；Redmi稳定引用导入通过，规则目标真实流量仍待扩展；见[溯源](custom-rule-target-projection-defect.md) |
| KREL-002 | ML Kit注册器无参构造器被R8删除，正式包打开扫码页崩溃 | Kotlin Release打包／依赖consumer rules | 已修并在Redmi签名R8包验证；见[溯源](release-mlkit-registrar-defect.md)，非Mihomo缺陷 |

## KCORE-001：TUN 启动保护缺口

- 原始位置：Flutter 固定基线的 `core/lib.go`，`TunHandler.start`、`handleProtect`、`installHooks`。TUN 栈先启动再返回 listener；原保护逻辑因 listener 为空而直接返回，且不传递 `Protect(fd)==false`。与 Flutter 基线共有，不能归为 Kotlin 独有差异。
- 影响：已进入活动 TUN hook 的出站 socket 可能未调用平台保护，或被拒绝后仍按成功继续拨号。此缺陷不等于已证明导致历史 TLS EOF。
- 修复：提交 `6ca697d118e124c133f6d7658676cb217c7d9a26`；`core/socket_protection.go` 在 hook 发布前持有回调，透传拒绝和 Control 错误，关闭等待已进入回调并拒绝迟到旧 gate。调用仍在 handler 锁外，避免初始化拨号回入死锁。
- 验证：[保护验收 JSON](acceptance/system-vpn-protection-redmi-20261105.json)、[ADR0020](adr/0020-tun-socket-protection-gate.md)。定向竞态验证包含保护相关4项；另3项为诊断边界。Redmi 两轮四次首请求 HTTP200，但 `callsDuringStart=0`，不能称真机观测到原窗口造成失败。
- 同步复查：比较上游是否在 listener 返回前已真实保护、是否透传 false/Control 错误、关闭是否释放回调且不无保护放行迟到 socket。只有语义等价且相关测试通过才撤掉本地 gate，不能只按同名函数或提交标题判断。

## KCORE-002：控制器异步重建竞态

- 原始位置：[固定基线 server.go](https://github.com/chen08209/Clash.Meta/blob/c5062921054902b25215a6a933e72ccd714c9bfa/hub/route/server.go#L92)，`ReCreateServer` 为 HTTP/TLS/Unix/Pipe 各开 goroutine；`start*` 无锁关闭、清空和写入全局服务指针。HTTP race 两端为原文件164/183行，其他 transport 使用相同结构。
- 触发：相邻 `core/config_test.go` 中 secret 更新和开启控制器连续调用 `patchController`。外层 `configMu` 只保护派发过程，不等待 route 后台任务。生产中快速切换控制器设置或重新应用配置也可触发同一交叠。
- 影响：数据竞态；旧请求可能在新请求之后执行，关闭新服务或恢复旧地址/secret。最后一次空配置关闭也可能被迟到启动覆盖。不能通过给测试加 Sleep 或只给异步函数加锁来保证最新请求生效。
- 原始证据：[上一组失败 JSON](acceptance/system-vpn-protection-redmi-20261105.json) 的 `go.fullRace` 和 `go.baselineOverlayRace`；当前与旧源码 overlay 均为同一 `httpServer` race。overlay 保留了新纯 Go helper/tests，不是干净旧基线全量。
- 修复不变量：在公开重建入口串行交接，返回前完成旧监听关闭和新监听准备；Serve 循环在锁外异步运行。显式保存 listener，关闭不能依赖 Serve 已登记它；空配置返回后不得由旧任务重开。保留 TCP/TLS secret 和 Unix/Pipe 空 secret 的既有区别。
- 修复提交：[核心 f83e9b10](https://github.com/lonnnnnng/Clash.Meta/commit/f83e9b1032ed02831457d4da5a414e063e932694)，仅修改 `hub/route/server.go`、新增 `server_test.go`；本组当时的父仓库 gitlink 固定此完整 SHA。实现决策见 [ADR0021](adr/0021-controller-lifecycle-and-source-defect-tracking.md)。
- Go 验证：本轮修改前一次父模块全量 race 为265/265通过，但相同两项控制器用例各重复20次共38通过/2失败，证明单次绿测会漏掉竞态。修复后父模块全量 race 265/265、相同压力40/40及嵌套 route 10/10通过；route 含同址HTTP40轮/TLS12轮/Unix12轮、64并发启闭、最终关闭、Serve未登记窗口、输入快照和嵌入/非嵌入路由。Windows Pipe 仅源码核验，未运行。
- Android 验证：[本轮验收 JSON](acceptance/controller-lifecycle-redmi-20261105.json)。build2/767项JVM、Debug/Test、未签名Release/R8及双Lint通过；Redmi final2精确4/4，其中控制器在同一运行会话完成6轮认证/密钥轮换、关闭后立即释放和嵌入配置写入拒绝，正式配置保持；另3项为模式/组件/旧菜单回归。独立Always-on默认冷启动/SIGKILL首请求两次HTTP200、纯代理恢复和前后保护通过，不推广历史TLS EOF因果、长期稳定性或其他系统。原始附件仅存本机 `../acceptance-artifacts/controller-race-20261105/`（工作区外层）；提交JSON含哈希索引。
- 同步复查：对比公开入口的完成边界、同址快速重绑、最终关闭、配置输入快照、四种 transport 和 listener 所有权；上游若只改指针锁，仍需验证旧请求覆盖与 Serve 未登记窗口。

## KCORE-003：TLS 校验失败泄漏监听器

- 原始位置：同一 Mihomo 固定基线 `hub/route/server.go` 的 `startTLS`。原205行 Listen 成功后，224–227行加载客户端 CA 或233–236行加载 ECH 失败直接返回，尚未发布 `tlsServer`，以后重建无法回收该 listener。
- 影响：无有效服务却持续占用端口；用户纠正 TLS 配置后仍可能绑定失败。与 KCORE-002 共处控制器生命周期，但证据和失败分支单独记录。
- 修复不变量：证书、客户端 CA 和 ECH 等可能失败的配置准备先完成，再申请监听端口；取得 listener 后由明确的服务实例负责关闭。
- 修复提交：与 KCORE-002 同为核心 `f83e9b1032ed02831457d4da5a414e063e932694`。最小复现对固定原始 `server.go` 使用测试 overlay，坏客户端 CA 和坏 ECH 两分支均出现 `TLS_INVALID_CONFIG_LEFT_PORT_BOUND`（含父项共3项失败）；完全相同的复现应用到修复源码3/3通过。overlay 仅作红绿证明，产品直接构建修复源码；正式 route 测试还验证先关闭旧服务、拒绝坏配置及纠正后立即复用端口。
- 验证索引：同一[本轮验收 JSON](acceptance/controller-lifecycle-redmi-20261105.json) 的 `go.tlsBaseline`、`go.tlsFixed` 与 `go.routeFinal`；Redmi只验嵌入HTTP控制器，TLS两失败分支的运行验证环境为macOS Go，不宣称Android TLS或Windows Pipe已经验过。
- 同步复查：检查每个成功 Listen 后的失败出口，必须有释放或明确的所有权移交。保留坏配置拒绝行为，不通过忽略校验或回退旧配置掩盖失败。

## KCORE-004：宿主测速超时未覆盖自动健康检查

- 来源：`chen08209/Clash.Meta:FlClash` 的 `25fb06997dd5245236a3301b0bad4852a3991a48`，随后由 `4a8e40cf`、`04f718e6`、`024245dc` 补齐 Provider 替换重测和 url-test 选择缓存行为。原 Kotlin 适配只把 `delayTestTimeout` 放在手动 `asyncTestDelay` 请求中，自动 Provider/URLTest 对未显式声明的 timeout 固定使用 5 秒。
- 影响：常规设置中的测速期限不会约束后台健康检查，且 Provider 更新后可能沿用旧轮次/首个无效节点；用户看到的手动测速和自动选择结果可能不一致。
- 修复：核心合并 `852d3ad1` 引入 `provider.SetDefaultTestTimeout`、显式 Provider timeout 查询、Provider 版本重测和 url-test 惰性失效；核心适配 `7038231e` 暴露查询给宿主。外层 `SetupParams.test-timeout`、`CoreBridge.setupConfig` 和 `CoreRuntimeManager` 在配置应用/失败回滚时传递毫秒期限，并把 `delayTestTimeout` 纳入 runtime key，设置变更会重新应用核心。
- 验证：内核定向 `go test -race ./adapter/provider ./adapter/outboundgroup ./common/singledo ./hub/route` 与外层 `go test ./...` 已通过；Kotlin Service/App 单测及 Core Debug 编译已通过。完整 APK、Redmi 真机自动 Provider/URLTest、跨进程重建与显式 Provider timeout 仍需在统一构建批次验收。
- 同步复查：以后只比较 `chen08209/Clash.Meta:FlClash` 的新实现；确认 `SetDefaultTestTimeout` 的全局状态在失败回滚/重启中随 setup 更新，确认 Provider 显式 timeout 仍覆盖宿主默认值。Flutter v0.9.3 的 UI/功能提交不能合入 Kotlin 主线。

## KCORE-005：Geo下载提前断流与请求连接生命周期

- 固定来源：7038231e的`component/http/http.go:73`，来源提交3564e96a；固定Flutter核心024245dc行为相同。只修自己的kclash-fixes，不同步官方提交。
- 证据：正式App内部mihomo请求确实命中github规则及非DIRECT链。手机curl HTTP/1.1交叉对照keep-alive4/4完整，Connection:close仅1/6完整；同版Go两种路径均close失败/keep成功，正文缺失时context未到期。远端具体丢尾代码无服务端证据，首轮504因果仍单列。
- 修正：核心`20bc0fc4`取消Android强制close，正文Close后回收本次请求及重定向的独立Transport；Do失败也清理。调用方显式close、证书验证、下载预算保持。Kotlin资源页按白名单显示真实错误类别，不泄露URL。
- 验证：HTTP五项race、父模块全量race、route race通过；旧源码两项连接回收红测保留。Android和Redmi原GitHub四资源实网、安装/服务恢复证据见[验收JSON](acceptance/geo-download-connection-redmi-20261109.json)。不换节点/不加速/不自动重试掩盖失败。
- 后续复核：旧网络现场四项出现TLS握手超时，随后部分请求返回504。用户报告换网后更新恢复；在Redmi上核心SOCKS对四个原始资源完整下载4/4、GEOSITE App单项通过。之后MMDB App单项在运行请求实际走到`CF-VLESS-WARP-8880`时又遇TLS握手超时，之前成功请求走`CF-VLESS-WARP-80`。这说明网络变化与成功相关，同时自动选择叶节点变化也是混杂因素；尚未构成固定网络/固定出口的A/B，不把后续失败回归为`Connection: close`源码缺陷，也不把整组资源更新稳定性标成通过。详见[换网复核](acceptance/geo-network-recurrence-redmi-20261109.json)。
- 同步复查：只有上游等价实现正文生命周期和重定向/失败回收，并通过对应回归及Android原址下载，才可撤销本地补丁。详细归因与边界见[专页](geo-download-connection-defect.md)。

## KCORE-006：Geo下载瞬断恢复缺口

- 固定来源：核心`20bc0fc4`的`component/updater/update_geo.go`四类资源仅一次`vehicle.Read`；与固定Flutter核心024245dc的文件blob同为`229833859f0806c427fb877dc0ea9542b7a92dfb`。本项是共享实现的恢复能力缺口，不证明历史TLS/504的远端根因。
- 修正：`464552e44ddf92affe5c41ee5a5d653a0e1e8daf`只在Geo下载层增加最多3次、1/2秒退避和165秒共享预算，遵守Retry-After/取消；白名单瞬断重试，原URL完整重下，校验/写入只执行一次。每次失败保留安全日志，最终只发一次终态，Kotlin错误分类识别尝试次数后缀。
- 验证：旧源码公开入口红测为一次504即失败，修复后恢复且保护旧文件；Go父模块及route/http/updater race通过，含真实TLS握手超时后成功。865项JVM、Debug/签名Release-R8/motion及双Lint通过；Redmi故障5场景、独立motion原GitHub四轮16/16完整正文（自动80→固定80→固定8880→自动2086）及正式包三轮12项更新通过。实网均首次成功，正式三轮为缓存校验路径，不与独立完整正文混称。
- 收尾：正式包`033d6c10…`同签名安装回读一致，正式配置/URL/选择保持，VPN运行；本轮独立包和手机输入副本清理。失败批次保留；旧网络具体层级、长期切网/蜂窝/OEM及其他历史异常不追认为已修。
- 同步复查：仅比较chen08209/Clash.Meta:FlClash后续等价恢复；撤销前复验白名单、共享预算、重定向重新取址、Retry-After/取消、唯一终态/旧文件保护与安全日志。详见[缺陷专页](geo-download-recovery-defect.md)、[验收JSON](acceptance/geo-download-recovery-redmi-20261110.json)。

## KCORE-007：CA文件读取成功掩盖内容无效

- 来源：当前核心464552e4的`component/ca/keypair.go:LoadCertificates`；该分支`ReadFile`成功时err=nil，随后`AppendCertsFromPEM=false`仍把nil赋给loadErr，最终返回空池与nil。
- 影响：文件路径指向普通文本或损坏PEM时，运行TLS配置/新增只读语义预检都可能误认为信任证书有效。不是已知TLS EOF、Provider恢复超时或旧配置变化的已证实原因。
- 复现：`TestLoadCertificatesRejectsReadableInvalidPEMFile`在自有临时home写普通文本，再调用原helper。原始git源码overlay的`invalid-ca-red2.log`明确失败“readable invalid certificate was accepted”；首轮测试未设置safe home只测到路径拒绝，已单列、不算红灯。
- 修正：文件读取成功且PEM未能加入任何证书时返回静态格式错误，读取失败保持原错误；新增有效PEM文件正例避免误伤。预检只返回安全分类，不输出该helper含候选原值的错误正文。
- 证据：本机`acceptance-artifacts/semantic-preflight-20261111/`保留red2及go-race3/4结果；Go普通和race包含正反例。固定修复提交`5fd3564fc10e3dea681b5928ac4b7b690d4d8a45`；最终906 JVM/双Lint/Release-R8及Redmi同源8/8（含有效CA文件/坏PEM）通过，产物/回拉SHA见[证据](acceptance/core-semantic-preflight-redmi-20261111.json)。尚未向上游发消息或PR。
- 同步复查：只跟随chen08209/Clash.Meta:FlClash，检查LoadCertificates是否已拒绝可读无效PEM，保留正反例；若上游等价修正，再按实际diff移除本地同义分支。

## KCORE-008：MKCP/Mekya危险参数未在入口拒绝

- 固定来源：核心`5fd3564fc10e3dea681b5928ac4b7b690d4d8a45`。MKCP飞行窗口使用`1000/TTI`作为除数，`TTI>1000`可能除零；Mekya负`PacketWritingBuffer`会在首次创建会话时分配负容量channel。不是旧TLS EOF、Provider超时或元数据变化的已证实原因。
- 复现边界：四个原入口overlay均未正确拒绝危险输入；仅证明缺失入口保护，不声称已在Redmi复现真实网络panic栈。
- 修复提交：`a2136a6d34ac7c6144ffb75f0e13c0b8735dfca2`。共享Validate在监听/拨号/客户端及VMess构造前执行，保留默认值和合法边界；同一约束用于只读预检。
- 验证与撤销条件：Go正反例/父模块与相关包race、VMess MKCP/Mekya定向端到端race通过；额外上游全入站测试存在回环超时，不称全套通过。仅随chen08209/Clash.Meta:FlClash同步，等上游等价修复并通过这些入口回归后撤销。见[缺陷专页](transport-config-validation-defect.md)、[本组证据](acceptance/core-semantic-extended-redmi-20261111.json)。

## KCORE-009：双栈等待结束误报空地址成功

- 固定来源：`a2136a6d`与本地`origin/FlClash=024245dc`的dns/resolver.go逐字节相同；A失败且AAAA未在追加窗口内完成时，LookupIP错误返回空地址/nil，原DNS失败丢失。
- 红绿证据：内存dnsClient以通道控制AAAA，原实现明确`count=0 errorPresent=false`；修复后返回原错误，正例仍保留已完成IPv6地址。不增加超时/请求/重试，不额外包装成不可重试错误。
- 固定修复：`42e9351626ff02b3161e95c96ed820a8e0227cf7`已推自有fork，同时增加显式源端口context的只读lookup观察点，宿主只留类别/摘要。不是旧TLS EOF或新node-dns现场的已证实原因。
- 复查：只随chen08209/Clash.Meta:FlClash同步；等价修复须通过空地址错误/IPv6正例、诊断默认停采/端口隔离、无原文输出及Go竞态。原始来源/取证边界见[专页](dns-lookup-empty-success-defect.md)。

## KCORE-010：VLESS 截断附加头吞掉读取错误

- 固定来源：自己的`9fb797d1`与唯一上游`FlClash=024245dc`中`transport/vless/conn.go`逐字节相同；`recvResponse`忽略附加头`io.CopyN`返回错误。
- 原红测声明4字节、只给0/2字节后EOF时错误返回nil；修正后原读取错误保留、握手读者不释放，完整头后的业务载荷仍保留。普通/缓冲读写和零载荷诊断回归通过。
- 固定修复`d43bbd751fe5eb95a599a6211423f645269ba57d`已推自有fork；Go双层race/Android检查和Redmi最终包通过构建门禁，网络5/8明确未全绿。真实失败尚未完成响应头，不能把该独立缺陷当成TLS超时根因。
- 只随chen08209/Clash.Meta:FlClash同步，等价返回错误且同一红绿回归通过后才撤销本地补丁，见[专页](vless-response-addon-defect.md)及[证据](acceptance/protocol-stage-redmi-20261111.json)。

## 2026-11-29：KNET-001、KCORE-012～015来源与撤销条件

- 固定产品起点：Kotlin `cc302b02`、核心 `d4877e3e`。唯一核心上游固定 `chen08209/Clash.Meta:FlClash` 的 `fea29264`，不直接取官方分支。Flutter只参考 `80cc61b0` 的精确默认值纠正，未合入Flutter提交。
- 原始位置及补丁：KNET-001为 `NetworkSettings.DEFAULT_BYPASS_DOMAINS`、`GlobalDnsSettingsPage.dnsDefault` 与 `config.DefaultRawConfig`；KCORE-012为 `parseSocksAddr`，KCORE-013为 `Http.StreamConnContext/shakeHandContext`，KCORE-014为 `Ssh.connect`，KCORE-015为 `age.DecryptBytes`。完整上游SHA、源码修改与边界见[本组同步记录](upstream-priority-fixes-20261129.md)。
- 失败证据：原核心SOCKS253端口错误／254切片panic；CONNECT合并首包丢失；age空key报no identities found；NCSI默认错字。真实SSH握手后注入写失败，旧SendRequest和Wait挂起；首轮SIGQUIT线程栈与修正测试超时后的有界红灯独立保留。修复后同用例及嵌套受影响包race通过。
- Kotlin修正只作用于网络元数据与DNS显式覆盖，null／空列表不变，用户其他条目保留；128项旧绕过列表展开最多净增9项，新上限137并覆盖二次保存。订阅源正文不回写；这是系统HTTP代理绕过，不恢复已删除的订阅HTTP域名白名单。
- 本地承重补丁保持：SSH继续用 `preflight.ReadFile`，只读预检／Geo重试和进度／控制器／诊断／网络重置均不撤销。未更改依赖或扩大协议范围；核心修复`a21457eee86c81e891f2cd25419971833efa66d2`已推送自有fork并回读验证，主仓固定该gitlink。
- 撤销条件：与唯一上游对应实现语义等价且同一正反例／race通过后，才整理重复补丁。不得因修复这些独立源码缺陷而认定历史网络TLS失败具有同一根因。Redmi独立包真实偏好往返／Android代理参数1/1通过且原键恢复；协议实网未新验。结果与原始日志索引见[验收摘要](acceptance/upstream-priority-fixes-20261129.json)。

## 未定因果调查：Always-on 首请求 TLS EOF

已保留旧包冷启动失败、随后同会话物理/TUN HTTPS 成功及修改版有限轮次通过证据。KCORE-001 修复静态可证明的保护缺口，KCORE-002/003 修复控制器生命周期；目前不能把这些修复直接认定为此前 TLS EOF 的确定根因。长期稳定性、蜂窝和其他 OEM 场景仍按 roadmap 单独验收。

新增[TLS单向流量调查](tls-one-way-flow-investigation.md)记录lookup/connect成功后254B上传、0B业务下载及不同最终端点的真实失败。内核`9fb797d1`只加受控观察点，未修改选路/超时/读写，不分配新产品缺陷编号；Provider保存错误与TLS失败分开保留，不能把KCORE-009或本组绿测写成它们的根因修复。

## 后续同步操作

1. Mihomo 只从 `chen08209/Clash.Meta` 的 `FlClash` 分支同步，不直接合并、cherry-pick 或移植 `MetaCubeX/mihomo` 的提交/PR；作者已吸收的官方改动可随其分支同步，完整规则见 [唯一代码同步来源](../.agents/upstream-sync.md#唯一代码同步来源2026-11-05-用户确认)。记录新 Flutter/Mihomo 固定 SHA，先逐项阅读上游对应实现与本台账；核心 fork 保留上游原始提交，不直接改写来源历史。
2. 用 gitlink 基线与核心修复提交比较实际补丁，逐条标记保留、等价已上游化、冲突需重做或不再适用，并记录判断证据。
3. 运行缺陷回归、Go 全量竞态和 Android 构建/真机回归；通过后更新本台账的提交、测试和撤销条件，再更新 gitlink。缺条件的测试明确保留未验，不自动移除补丁。
4. 新发现源码缺陷先分配编号，记录来源/复现/影响/修复提交/验证/同步复查条件；未定因果保持调查状态。未经用户指示不向上游发 Issue、评论或 PR。
