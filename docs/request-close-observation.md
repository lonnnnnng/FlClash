# 请求关闭终态链路

日期：2026-11-29。参考唯一批准Flutter `deba70d80d2af509171f9c6465de9d14719f0399` 的 `core/request_traffic.go`。本组为诊断增强第一切片，不改Mihomo gitlink，不将整个Flutter诊断实现移植到Kotlin。

## 修复

旧核心适配层只在上传/下载计数变化时发更新，零字节或最后字节早已上报的关闭不会通知界面。现在`RequestTraffic.closed`显式携带关闭终态；仍保留初次登记fresh保护和最多5次重投，避免tracker尚未登记就误判关闭。每次事件最多256条，与Bridge限制一致；只删除已接受批次的关闭tracker，失败批次单独重投，防同轮300条关闭在接收端截断后永久遗失。

Bridge/model、最近请求和诊断副本共同接收；closed只从false变true，累计流量不被迟到小值覆盖，迟到初始事件不复活记录。无元数据ID不凭空新建。列表/详情显示已关闭，详情打开时接收同ID更新，历史清除后仍保留快照，重建恢复；导出明确closed或unconfirmed，无关闭字段不等于仍活跃。

诊断采样结束后仍只补收已有ID的关闭终态及最终计数，不收新请求/DNS/日志，不改变PASS/FAIL与结束时间。原因是核心1秒轮询加fresh保护可能晚于短探针结束；不把末次晚到关闭丢掉。

## 验证边界与后续

Go真实pipe Tracker验证零字节关闭、重投、成功后无重复，以及300条关闭/丢一批/只重投该批；Kotlin验证严格Boolean、缺字段、迟到初始/流量、两个reducer与结束后补终态。POCO用正式组件确认打开详情实时关闭、历史清空后重建和相邻四Tab/搜索/详情行为；设备用例是受控事件UI，不冒充新增真实公网关闭时序。最终数量与证据见配套JSON。

截至2026-11-29尚未实现：最终拨号失败请求实体、运行规则表与请求规则位置、请求上下文DNS回执。这里保留当时的阶段快照；2026-11-30的接续结果见下节。网络活动仍保持四Tab单入口。

首轮字段误加到probe payload导致编译失败，已纠正到connection payload；失败日志保留。审查发现批量截断与短诊断提前结束两问题均已修并补回归。完整菜单收益与视觉一致性仍PARTIAL，玻璃默认关闭。

最终共同构建：App641／Core40／Service234项JVM零失败；Motion/Test、Release-R8、最终串行双Lint零错误及MLKit DEX通过。POCO服务面板2/2＋请求详情/四Tab3/3共5/5，服务独立实网记录1/1另列，不能累加为6项公网成功。2张深浅PNG已校验并目视。两个独立测试包已按安装SHA回收，原1.yaml／原版与隔离参考安装信息／系统设置保持。未提交、推送或发布，公开版仍0.1.25。[验收摘要](acceptance/request-close-poco-20261129.json)。

## 2026-11-30：拨号失败、运行规则位置与请求上下文 DNS 接续

终次 TCP/UDP 拨号失败现在会作为独立失败请求进入请求事件流；不加入活动 tracker。事件仅在观测 token 仍属于当前核心会话时发送，取消与停机后的迟到事件丢弃；错误只映射到有限类别，不透传原始错误字符串。拨号目标记录的是失败前实际交给拨号器的代理名，不在失败后读取会变化的策略组成员。

规则位置由实际规则循环记录为`generation + scope + zero-based index`。顶层和非零子规则scope均有实际匹配循环断言。运行规则表按相同代次和范围分页读取；配置重载或范围消失时返回 stale，详情拒绝拿旧序号解释新表。UI显示一基序号供人阅读，传输和定位仍使用零基索引。

DNS记录绑定请求自己的 resolver context，包含该调用方实际收到的 A/AAAA 状态、缓存标记和地址，最多保存8条并统计省略数。singleflight共享上游查询时，每个等待者仍各自收到回执；这说明请求上下文能看到解析结果，不等于将共享上游网络交换唯一归因给其中一个请求。缓存/fake-IP及复杂 Rematch/子规则边界仍须按场景另验。

Go race定向测试覆盖TCP与UDP终次失败路径、失败请求脱敏、运行规则分页/代次失效、顶层与子规则实际索引、8条DNS上限、并发规则写入与DNS回执冻结，以及两个共享singleflight调用方各自收到结果。Kotlin Bridge 42项、ViewModel 23项通过；POCO F2 Pro/API36用非空子规则scope的受控详情fixture最终4/4，验证失败字段、规则页定位、DNS详情与状态恢复，以及关闭详情/四Tab搜索回归。测试不是公网实流量或VPN E2E；正式配置未读取，核心/VPN未启动。Motion应用和测试包仍安装在设备上，SHA与本机产物一致；`com.follow.clash`未操作。

最终定向日志见[验收JSON](acceptance/request-failure-rule-dns-poco-20261130.json)及本机附件`../acceptance-artifacts/request-failure-rule-dns-poco-20261130/`。Motion/Test构建通过；本组未重跑Release-R8与全量Lint，未提交、推送或发布。

### 2026-11-30 接续：本机回环真实 UDP 请求、规则重载与 DNS 边界

把上一小节列出的三类本机边界补成race回归。UDP用例从公开`Tunnel.HandleUDPPacket`进入核心，经过真实UDP入站packet适配器和真实SOCKS5 outbound TCP socket；仅连接本机`127.0.0.1`服务器。服务器收到完整UDP ASSOCIATE后截断回复，内核重试结束后发出终态请求，packet被释放。相同用例连续3次通过。它证明真实UDP请求路径与拨号失败事件相连；底层代理控制传输是TCP，不代表真实公网、VPN/TUN或UDP数据报目的端失败。

规则用例先通过实际匹配循环命中子规则第1项并留住旧generation，再调用真实`UpdateRules`换正文；旧position查询返回stale/空行，新generation读到替换正文。DNS用真实内存Resolver/cache分别验证miss后hit的观察字段；fake-IP用真实内存fake pool将地址反查为主机，再通过请求context resolver回执检查A记录、initiator和地址均被同一request observation冻结。DNS fixture的上游本身为受控resolver，不是回环DNS UDP报文，也不证明共享singleflight上游包的唯一请求归属。

整组父Go请求观察、Mihomo tunnel/dns和本次四项扩展在race detector下通过；未操作Android设备、未读取1.yaml、未启动VPN。具体命令输出见[持续验收日志](../../acceptance-artifacts/request-failure-rule-dns-poco-20261130/go-race-continuation.log)和[回环重复日志](../../acceptance-artifacts/request-failure-rule-dns-poco-20261130/loopback-udp-repeat.log)，本机验收附件由父目录中的[证据JSON](acceptance/request-failure-rule-dns-poco-20261130.json)索引。

以上为本阶段边界；后续回环DNS、Redmi绑定VPN的DNS和核心活动连接重载结果见下方接续记录。中间每一轮Rematch路径仍不保存为完整历史；完整视觉与菜单慢帧独立保留。

### 2026-11-30 接续：POCO隔离包本地代理真实运行

POCO F2 Pro/API36 的 `.motion` 隔离包从空库导入经SHA校验的工作区 `1.yaml` 副本，临时关闭 VPN 接管并用核心回读的生效 `mixed-port` 发起本机 SOCKS 请求到已确认关闭的 loopback TCP 端口。终态失败记录实际到达 `CoreBridge` 与 `MainViewModel`；请求携带的运行 `generation/scope/index` 随后从同会话规则分页读取到对应规则行。只更新了 `.motion.test`，应用 APK 字节未变化。

先前以未解析的 `localhost` 目标复测时，失败事件与规则表仍贯通，但 request observation 的 DNS 数量为 0；该次名称未产生可见 A/AAAA lookup。随后由下方专用回环 DNS 用例补上同请求 DNS 回执的真机验证。

### 2026-11-30 接续：POCO回环 DNS 回执冻结到同一失败请求

POCO F2 Pro/API36 的 `.motion` 隔离包使用随机生成的 `.invalid` 测试域名，并把本轮 DNS resolver 指向测试进程自建的 `127.0.0.1` UDP responder。Responder 为该测试名返回 `127.0.0.1`；随后真实核心通过本机 SOCKS 接受未解析域名，并向已确认关闭的本机 TCP 端口拨号。最终失败请求的同一 observation 含 8 条 DNS 记录，其中包含该名称未缓存的 A/NOERROR/127.0.0.1 回执；Responder 收到11次该测试域名查询并返回1个A响应。规则目标组临时固定为DIRECT，规则页仍按该失败请求的同代 `generation/scope/index` 读回匹配行。具名AndroidTest最终1/1通过。

这验证的是本机真实 UDP DNS 报文、核心请求路径以及调用方可见 DNS 结果与同一失败请求的关联。未访问公网、未请求公网 DNS、未启用 VPN/TUN，也没有把共享 singleflight 上游交换唯一归给某一个等待请求；因此不能外推为远端 DNS 或 VPN 路由验收。

用例清理后隔离库为0条、核心STOPPED、VPN偏好恢复、授权状态未变、无运行服务/VPN network provider/`tun0`，临时输入不存在，Flutter参考包未触碰。随后只读独立 preflight 再确认 Profile 数0、核心STOPPED、staged config不存在；该时点 VPN 授权为未授予，VPN期望开关偏好为`true`（恢复值），设备上仍无服务、VPN provider或`tun0`。Motion APK SHA `5467250834b0b399ca1ead78ddc9a31063c9deefb04e97484efcd26c3af3eeba`；AndroidTest APK SHA `ba4e28ef001fa378fa165ab128239feeb0e7f7c2bbc38ae24128236333c50614`，与POCO安装包一致。日志及其SHA见[验收JSON](acceptance/request-failure-rule-dns-poco-20261130.json)和`../acceptance-artifacts/request-failure-rule-dns-poco-20261130/`。

### 2026-11-30 接续：Redmi TUN DNS、共享查询归属与活动连接规则重载

用户本轮指定改用 Redmi Note 8 Pro（`wsvwypiz7xwslvl7`、API36）。最终 `VpnDnsRuntimeLiveTest#authorizedLocalFileProfileAnswersDnsOnBoundVpnNetwork` 严格版1/1通过。输入只取原 `1.yaml` 的SHA校验副本；临时全局DNS覆写为redir-host及测试自建回环UDP responder，退出后恢复原偏好及原始键集合。通过前台验收Activity的 `startActivityForResult` 完成Android系统VPN确认，再由真实 `CoreRuntimeManager` 启动TUN。

UDP socket显式绑定真实VPN Network，向VPN DNS `198.18.0.2:53`发起随机`.invalid`查询。响应校验QR/opcode/截断/RCODE、transaction ID、Question和实际A/IN/127.0.0.1内容；随后同一VPN Network的系统resolver也返回127.0.0.1。Responder实际收到1个目标查询、返回1个A响应，另19个查询返回NXDOMAIN。后一次系统解析可能复用缓存，不冒充第二次上游交换。此证据覆盖VPN/TUN入口到核心resolver、再到测试自有回环上游的路由；没有公网DNS上游、独立普通UID默认路由、TCP/53或IPv6证据。原配置保留IP节点和健康检查，因此不从DNS responder范围推断整个设备没有其他公网流量。

`TestConcurrentRequestObserversEachReceiveSharedDNSResult` 使用DoChan注册后的等待屏障，保证两个调用并发共享同一未缓存查询；只产生一个上游QueryRecord，initiator为首发调用者类别，两个调用者各收到自己类别的结果回执。这里没有request ID或exchange ID。共享查询在语义上有多个消费者，首发类别不等于唯一请求所有者；本轮确认这一语义，不新增虚假的唯一归属字段。

`TestRealNestedRematchConnectionSurvivesRuleReload` 在外部Go测试包使用真实内存Provider、两层Selector、两个Rematch适配器、REMATCH-NAME规则及真实入/出站loopback TCP socket。最终命中`scope-b`零基1号规则，运行规则页可定位。活动连接持续回显时调用生产`UpdateRules`删除旧scope并替换路由：旧tracker、原代次/规则位置及DIRECT链保持，重载后继续回显；查询旧位置返回stale/空行；新连接使用新代次、顶层0号规则和`after-route`出口。另有生产规则循环的循环停止位置回归（Rematch metadata更新夹具），不可表述为中间所有轮次均有记录。此处验证macOS Go核心热替换规则，不包含Android完整Profile apply/TUN重建或详情页连续运行。

最终5个具名Go用例每个连续3次race通过，共15次执行；不是15个不同用例。Motion应用APK复用，最终AndroidTest构建通过；本轮未重跑JVM、全量Lint或Release-R8。代码改动均为验收测试及文档，未改变产品DNS/路由行为，既有工作树改动保留。

失败记录保留：tunnel内部测试直接导入Outbound形成导入环，改为外部tunnel_test完成真实适配器集成；最初空Selector未提供成员Provider，补成生产内存Provider后通过；人工旧连接夹具未设RUNNING，随后由更强的真实socket用例替代。Android测试首次误设全局DNS不支持的enable字段、编译缺少Flow.first/suspend清理、前台Activity包名错误均已纠正。POCO和Redmi前两次授权等待均因普通startActivity未建立授权结果关系超时，不能只归因POCO被另一任务占用；最终前台Activity路径通过。

最终独立后检确认空库、核心STOPPED、无staged config、VPN偏好恢复；Redmi新装的两个隔离包按最终SHA回收，外部无VPN provider/服务/`tun0`、临时输入和本轮截图已删除。系统授权在测试期间授予隔离包，随后包已卸载；未操作`com.follow.clash`。原1.yaml的SHA、34220字节及mtime保持，未上传。POCO既有两个隔离包保留，未重新占用它的前台。原始日志、失败边界、最终安装SHA及源码摘要见[本轮证据](acceptance/request-boundaries-redmi-20261130.json)。未提交、推送或发布。
