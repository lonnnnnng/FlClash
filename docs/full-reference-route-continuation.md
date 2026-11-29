# 完整 Flutter 路线、面板与菜单对照

KUI-VIS-104，2026-11-29。Kotlin起点`91c4964d`，核心仍为`a21457ee`；仅使用POCO F2 Pro（`31936bb6`／API36），玻璃关闭。用户已本人完成完整隔离参考包声明，本组实际打开工具页，不再把声明作为后续阻塞。

## 本次完成

- 完整Flutter实际MainActivity的DNS路线84.260567秒／1680帧：工具→进阶配置→DNS→逐项添加→监听IME输入→fake-ip／IPv6→Nameserver新增→保存→退出重开→列表回读。另补Prefer H3，使最终截图与Kotlin五字段相同；全局DNS最终逐项恢复为空。
- 完整Flutter Sniffer路线97.545878秒／1521帧：自定义配置→更多→域名嗅探→两项普通域名列表→HTTP两项端口→新增9090草稿／重置确认→目标菜单→退出重开。参考配置通过真实SAF选择原1.yaml字节一致副本导入；只改分区字段，没有替换工作区原文件。原配置是自定义模型转换导入，不能称原文无损导入。
- 完整Flutter资源路线50.759044秒／2488帧：工具→资源→自动更新间隔24→48→重开→恢复24→MMDB长按编辑／URI键盘→取消→自动更新恢复关闭→返回工具。未手动触发资源同步；导入自定义配置可加载其远程Provider，安全模式只限制VPN／监听等，不能声称核心完全不初始化。
- Kotlin最终三条具名MainActivity路线各1/1；DNS草稿重建／保存回读、Sniffer协议／普通域名／目标回执与Room回读、资源浮框错误／保存／重置／取消通过。最终33张PNG，参考关键状态23张PNG，均核对摘要／尺寸并目视。Kotlin两段录像55.052156／59.542389秒，所有最终录像PTS严格递增，仅作交互证据。

## 布局修正

真实同字段对照发现DNS首组重复叠加组间24dp，现首个可见分组用10dp，后续分组保留24dp。Sniffer／NTP共用分区父页、协议页和列表子页标题栏统一72dp、返回按钮40dp；协议／列表正文上沿从20dp调为12dp，保持原正文锚点。保存、错误回执、重建和字段语义未改。

旧完整参考为0.9.3/code2026110401，SHA`0d3ab0ee…109d3`、基线`be847366`／Prism`63450c0`；源码对齐仍参考`deba70d8`。旧包只有11项全局DNS，不能证明后增`use-hosts/use-system-hosts/respect-rules/cache-algorithm`的运行视觉；旧强制DNS映射说明与空列表恢复继承也不移回新版。完整路线已实际运行，不代表所有页面或逐像素／逐帧等价：开关材质、字形／行高、容器形变、逐项动效和其余面板仍有差异。

## 菜单性能

同POCO、同空库、同系统动画、同20秒配置，按优化前→当前→当前→优化前采四轮，每轮8次开合。两端都是带菜单标记的R8诊断包；录像／截图／Instrumentation不与采样并发。优化前APK来自保留的`d9dec013`历史验收产物，本轮验SHA但未重建该历史源码；整包差异不能单因果归于液滴实现。新查询`tool/perfetto_menu_phase_frames.sql`按每个阶段slice id、实际frame id分列首开／七次暖开／八次关闭。

| 指标 | 优化前两轮 | 当前两轮 |
| --- | --- | --- |
| 首开最大UI帧 | 74.489／106.467ms | 82.003／83.591ms |
| 暖开deadline／dropped | 6／6、10／7 | 5／5、8／6 |
| 关闭deadline／dropped | 0／0、1／1 | 0／0、0／0 |
| 阴影绘制峰值 | 7.461／7.835ms | 4.315／5.696ms |

当前阴影峰值较低，但总体慢帧、首开与关闭没有稳定收益结论。四轮均能通过flow关联组合释放中的同步Binder到system_server窗口移除：app-binder中位约6.4～6.9ms，Compose:onForgotten中位约12.0～13.2ms；切片互相包含，不能相加。KGSL等待与阶段有交集，不能直接认定GPU主因。GPU执行slice为0、FrameTimeline fence字段空，Shader编译仍见约23～27ms包容切片。

全局discarded为77／79／81／83；同配置空闲控制中目标进程全部停止、无菜单操作仍为85，session buffer loss／overwrite均0。它不能当菜单丢帧数，producer归属仍未知。首批“带标记基线／无标记当前”不满足阶段比较，完整保留但不进入上表；首批还在第一轮做过service query，因此只作诊断。性能仍PARTIAL。

## 构建与保护

632项App Motion JVM零失败／错误／跳过；Motion/Test、未签名Release-R8和带标记Performance-R8构建通过，Motion／Release Lint均0错误／12警告／1提示；2182组双语资源和Release扫码DEX门禁通过。本组没有Go／Service全量复跑或签名发布APK安装。

原1.yaml的SHA／字节数／mtimeNs保持，未上传；Kotlin临时行／正文与偏好／选择保护通过。Motion/Test/Performance三包和20个精确设备文件已核SHA回收，原版com.follow.clash版本／安装元数据保持。完整参考包保留：本轮VIS104-reference配置已由UI确认删除、全局DNS和资源设置已恢复；导入时生成的共享节点／规则资源仍只留在full.dev参考库，未清应用数据或重置本人声明。参考进程收尾停止。

本组未提交／推送／发版，公开版仍0.1.24。下一步继续其余子页／面板与当前上游连续形变，再优化首次Popup／关闭释放及GPU归因；测速A/B/A独立成组，其后才推进上游服务检测和诊断增强。

[验收摘要](acceptance/full-reference-routes-poco-20261129.json)，本机录像／截图／trace见其`rawEvidenceRoot`。

2026-11-29 VIS-107补充：本页菜单“首开最大UI帧”仅指open-window动画标记内，遗漏的首次建窗帧现单列：旧基线71.768／67.600ms、当时当前64.758／73.348ms。详见[统计修正](extension-chrome-reference-alignment.md)，原表数值保留，不再称其覆盖首次建窗全部成本。
