# 扩展整页转场、快捷面板与首次建窗统计

KUI-VIS-107，2026-11-29。Kotlin 起点 `91c4964d`，包含尚未提交的 VIS-104～106；核心仍为 `a21457ee`。本轮仅 POCO F2 Pro `31936bb6`／API36，玻璃关闭。主题、语言、更新检查保持 Kotlin 现状。

## 整页与面板

`ProfileEditorPage` 分离为 `ProfileEditorWindow` 与 `ProfileEditorPageContent`：普通编辑入口继续走同一外观/保存树；扩展三级页改为单个窗口中整体切换。标题、返回、操作区和正文现在共享一条450ms进退场动画，72dp工具栏与40dp返回按钮统一；窗口初始进入仅执行一次。转场宿主保留固定不透明底面，避免新旧页同时淡变时透出系统遮罩而闪灰。退出页按自己的快照渲染并拦截触摸/按键；保存控制器与回执仍只有一份，三级滚动状态独立保留。

快捷操作预设面板改用分组实色表面，只有选中项显示24dp勾标，尾部槽固定，长规则不会随选择跳宽。七组规则正文、多选、取消与确认逻辑保持。依据固定 Flutter `deba70d8:lib/features/form/rule_preset.dart` 及其 Prism `cae9a435:lib/list_selected.dart`、`selection_mark.dart`；技能 `app-style-design` 仅用于排版和连续转场检查，不替代实机证据。

独立复核确认 registry、safeDrawing、IME避让和嵌入页路径仍保留。初次 Lint 报新增的未使用 Modifier 可选参数顺序问题，移除多余参数后恢复原警告数。

## 完整 Flutter 运行对照

在完整隔离 `com.lonnnnnng.kclash.reference.full.dev` 中，经过真实 ACTION_OPEN_DOCUMENT 选择原 `1.yaml` 的字节一致临时副本，创建本轮 `vis107-original.yaml` FILE 配置。没有使用CUSTOM入口冒充扩展入口，没有打开VPN。安全模式仍可能初始化核心/校验/资源，不能称核心完全未运行。

完整路线为配置卡菜单→扩展→快捷操作选择/取消→控制全局附加规则→全局规则Sheet→快捷操作选择/取消→逐级返回→退出并重新进入扩展，52.092744秒／620帧；另有空态、全局规则编辑和恢复截图。初始全局规则为空，本轮只加入一条STUN预设用于非空对照；结束通过真实UI删除该规则与临时FILE配置，确认全局规则和配置均恢复为空。原版 `com.follow.clash` 未操作。

运行参考仍是旧0.9.3／`be847366`：它的第三级是Sheet，Kotlin当前为整页；第二／三级搜索位置、规则行结构、部分字形/材质仍有差异。最新固定 `deba70d8` 已把标准/脚本互斥模式改成脚本与附加规则并列组合，本轮没有更改功能模型。**完整路线已实走，不代表最新版功能或全部页面逐像素／逐帧一致。**

## 菜单性能的新证据

原 `perfetto_menu_phase_frames.sql` 以 `open-window` 为起点，但该标记在 `LaunchedEffect` 才开始，首个Popup组合/测量帧已结束。新增 `perfetto_menu_construction_frames.sql`，从上次关闭结束至本次打开标记间寻找实际 `popup-content-compose`，再映射所属UI根帧；找不到时保留空值，不按最近长帧猜测。

四条旧有效trace重新计算后，首次建窗为基线71.768／67.600ms、当前64.758／73.348ms；此前74～106／82～84ms描述的是后续打开动画阶段最大UI帧，不能替代建窗时间。

本轮独立诊断R8、空库、核心停止、每轮8次开合，采两轮当前trace；无截图、录屏、Instrumentation并发。首次建窗71.694／69.952ms，其中Running50.486／55.627ms；首次Popup组合6.864／8.960ms，根测量6.839／7.585ms。后续打开动画最大UI帧71.450／24.076ms，波动明显。组合、测量、布局和绘制是互相包含的区间，不可相加成总成本。

新trace全局discarded87／89，buffer覆写/丢失指标为0；仍不能归属到菜单帧。fence状态字段继续为空。关闭同步Binder移窗中位6.241／6.746ms，处于Compose释放12.735／12.600ms内；对应UI根帧中位17.942／17.999ms。互相包含不能相加。关闭同步移窗与Compose释放链继续保留；没有将等待删除以制造较短数字。本轮未改菜单算法，也没有稳定性能收益结论。此前已撤回的固有测宽候选不重开；三角方向缓存仅是未实验候选，不能写作已优化。

## 验收与接续

最终20项回归＋真实DNS路线1项＋正式组件深浅自然路线1项，共22/22；93张最终PNG核对摘要/尺寸并检查关键状态。634项App Motion JVM、Motion/Test／未签名Release-R8／诊断Performance-R8构建通过；Motion和Release Lint均0错误／12警告／1提示，Release扫码DEX门禁通过。Kotlin最终两录像55.716778秒／1421帧、41.883644秒／1173帧，参考52.092744秒／620帧，PTS均严格递增。

原1.yaml的SHA／大小／mtimeNs、原版安装信息和系统字号／旋转／动画设置保持；临时FILE配置和STUN规则经UI删除，隔离参考恢复原空配置／空全局规则。Motion/Test/Performance三包及9个精确设备文件核SHA后清理。Performance采于移除未使用Modifier参数及补扩展背景之前，菜单代码未变；不冒充最终全应用性能。

构建、具名真机结果、录像、保护与精确清理以 [验收JSON](acceptance/extension-chrome-poco-20261129.json) 为准；原始证据 `../acceptance-artifacts/extension-chrome-poco-20261129/`。初批标题栏用例在返回未稳定时冻结时钟，导致找不到根入口；已修正测试等待并改用未裁剪坐标测位移，原失败保留。随后截图发现缺少宿主底面导致中间帧闪灰，补固定实色背景和像素断言；修复前截图独立保留。

下一步：扩展搜索停靠/规则行与剩余输入面板，最新Flutter扩展组合模型单独评估；菜单优先分解首次建窗的组合、remember和绘制CPU成本，再以同设备同流程验证候选。GPU/fence及discarded归属仍未闭环，测速A/B/A继续独立。VIS-104～107已于2026-11-29随`b94c89f6`提交；未推送或发版，公开版本仍0.1.24。
