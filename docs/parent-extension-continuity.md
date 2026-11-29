# 父列表增删与扩展三级页面转场

KUI-VIS-106，2026-11-29。起点 `91c4964d`，保留 VIS-104／105 未提交修改，核心 `a21457ee` 未变；指定 POCO F2 Pro `31936bb6`／API36。玻璃关闭，主题／语言／更新检查不参与上游对齐。

## 实现与来源

NTP／Sniffer 非空父列表原先直接替换行，删除时下一行会立即上移。新增 `RetainedEntryColumn`，按稳定字段身份保留退出值和顺序：初次已有条目稳定显示，新增项展开淡入，删除项冻结最后有效值并收起；动画中重加复用现有身份反向展开，旧退出回调不能删除新项。保存失败保持原行，成功回执改变数据后才开始动画。协议组最后一行消失时，标题／卡片／脚注整体退场，内部行不再叠加第二次收缩；全列表变空继续沿既有空态过渡。

来源为固定 Flutter `deba70d80d2af509171f9c6465de9d14719f0399:lib/views/config/override.dart` 的两层 `AnimatedEntries`；其 Prism gitlink `cae9a43572bddb9b20b9350ef7fde3f434a758c7:lib/animated_entries.dart` 的 `sync`、`keepLeaving`、`EntryTransition`。本轮读取精确 Git 对象，未把参考工作树其他版本当成来源。300ms、尺寸 easeInOutCubic、后半程透明度沿既有 `SelectionEntryTransition`，只新增可选初始进度，默认行为保持。

扩展页原先三级共用一个 ScrollState，并直接替换内容。现在在同一窗口内按层级执行双向正文转场：450ms、四分之一宽位移、进入180ms淡入／68ms延后、退出135ms淡出；复用项目已有 shared-axis 参数。三份滚动状态独立保存并绑定 Profile，短子页不能挤掉长父页的位置。退出层使用自己的不可变页面快照，禁用触摸／按键及语义；保存回执、确认框和控制器仍只保留一份。配置切换会丢弃旧页面树和本地表单状态。

扩展对应固定 Flutter `lib/views/profiles/extend/added_rules.dart`、`lib/views/config/rules.dart` 的独立页面层级。当前完成的是**正文双向过渡**，标题／工具栏仍由原单窗宿主直接更新；完整 chrome 同步运动和最新版 Flutter 扩展页整条实机对照仍待补，不能写为整页逐帧等价。

## 本轮发现与修正

- VIS-105 首轮 POCO 2项回归中1项失败：96ms入场取消后宽度从922.293px继续变为908.378px。原因是等待外部关闭状态的 `LaunchedEffect` 才反向，多跑了一帧；`MoreListEntryDialog` 现同步调用自身 `ScalarDialogMotion.close()`，共享壳接收该动效对象。最终深浅入场／提前取消／稳定淡出检查通过，原失败保留。
- 独立静态复核发现扩展“上移／下移”会提交冻结的 `shown.ordered`。移动和提交同一回调执行，显示快照尚未更新；已改回读取活动页的当前 `ordered`，并用既有排序／批删回归验收。该问题是本批未发布候选回归，不记为历史正式版缺陷。
- 自然时钟测试首次编译因未声明 `density` 失败，修正为目标设备 displayMetrics 后通过。生产代码无对应编译缺陷。

## 验证与边界

- 634项 App Motion JVM，失败／错误／跳过均0；新增2项验证退出项邻接顺序与同身份重加不重复。
- Motion/Test、未签名Release-R8构建及双Lint通过；两种Lint均0错误／12警告／1提示。Release ML Kit DEX门禁通过。
- POCO组件首批15/15；最终安装包另跑17项（包含删除失败／等待回执），最终17/17，另两条自然路线各1/1；总计19/19，83张最终PNG摘要／尺寸核对。安装App/Test回拉与本地产物SHA一致。
- 真实MainActivity DNS路线1/1：IME输入、单项草稿、Activity重建、保存回读及原DNS／外观键恢复，55.768278秒／1372帧。
- 正式组件自然时钟父列表／扩展路线1/1，深浅各一遍，34.004078秒／870帧；不接Room／网络／核心，不冒充完整MainActivity扩展应用链。
- 完整隔离Flutter参考的Nameserver输入路线30.777911秒／719帧；空值错误、输入、单项确认和保存已留证，DNS最终通过UI移除恢复原空态。参考仍是旧0.9.3，不能证明最新版所有字段或面板一致。
- 三份录像的PTS严格递增；静态图、中间帧、系统时钟录像分开记录，不以录屏帧率宣称性能收益。本轮未采菜单Perfetto，也未解决discarded／GPU/fence来源。

原1.yaml摘要／大小／mtimeNs、原版安装信息及系统设置保持。仅本轮Motion双包和4个精确设备文件核SHA后清理，隔离Flutter DNS恢复为空。完整数据、源码摘要、APK和清理核验见 [验收索引](acceptance/parent-extension-continuity-poco-20261129.json)，原始附件在 `../acceptance-artifacts/parent-extension-continuity-poco-20261129/`。没有提交、推送或发版，公开版本仍0.1.24。

下一步：扩展三级页完整Flutter同态路线及标题栏同步转场，其余有内容子页／面板精确排版；随后菜单同设备性能对照。测速A/B/A仍独立成组，上游增强在其后。

2026-11-29接续：标题栏同步和固定转场背景、快捷操作面板及完整旧Flutter FILE扩展路线已于VIS-107补齐，见[最新记录](extension-chrome-reference-alignment.md)。本页正文-only与“下一步标题栏”描述是106当时边界。
