# 列表输入浮框与连续退场

KUI-VIS-105，2026-11-29。Kotlin 起点 `91c4964d`，保留未提交的 VIS-104 布局修改，核心仍为 `a21457ee`。本组已完成实现、构建及POCO **8/8** 具名回归；接续结果并入VIS-106最终19/19。未提交、推送或发布。

## 本组实现

DNS 列表和 Sniffer 域名／协议端口列表原先使用独立静态 Dialog；现在共用 `FloatingInputDialog` 和 `ScalarDialogMotion`。保持原版单个全宽“确定”，新增单按钮能力不改变其他双按钮调用者。

- 入场沿现有 404ms 时间轴从 1.2 倍缩放淡入；取消或成功确认冻结当前缩放并淡出，提前返回沿当前进度反向。
- 确认立即执行校验、更新父列表草稿；仅窗口移除等待退出结束。父列表保存仍是单独持久化动作，DNS 明确空列表与 Sniffer 恢复继承的业务差异保持。
- 同步保存关闭意图，防止首帧前双击／迟到确认重复追加；恢复关闭中的窗口只结束退场，不重新提交。
- 复用输入框焦点／错误描边和 IME Done；错误时保留输入和键盘，成功／取消后清焦收键盘。
- 两个列表全程传递 `TextFieldValue`，保留选区；DNS 4096 长度限制保持。系统 dim 清零，遮罩随浮框透明度绘制，避免两层压暗。

实现位置：`MoreListEditorChrome.kt`、`FloatingInputDialog.kt`、`MoreListEditor.kt`、`GlobalDnsListEditor.kt`。未改 Go、服务、数据库 schema 或网络逻辑。

## 技能怎样用于本项目

本轮采用本机 `app-style-design` 的 `flclash` 风格，组合 `ui-continuity`／`overlay-selection`，用于检查共享组件、状态与转场。它可以帮助发现遗漏，但不能替代当前上游源码和真机同状态对照；不会按技能推荐颜色重涂产品，也不自动启用玻璃。主题、语言、检测更新继续保持 Kotlin 现状。

技能固定参考为旧 `be847366`／Prism `63450c0`。本轮另核对当前固定 Flutter `deba70d80d2af509171f9c6465de9d14719f0399`：`lib/features/form/list_edit_view.dart` 通过 `showCommonDialog` 打开 `EntryDialog`；`lib/widgets/input.dart` 仅一个确认动作、文本键盘、输入校验与提交回调；`test/widgets/common_dialog_test.dart` 明确验证 1.2→1 入场、退出保持大小并降低透明度。404ms 继续复用项目已有且已单测的时间轴，未声称独立验证新 Prism 依赖内部参数。

## 本地验证与设备边界

最初本地632项App JVM通过；真机接续修正入场取消多跑一帧的问题后，最终源码634项App JVM、Motion/Test、未签名Release-R8及双Lint通过，双Lint均0错误／12警告／1提示，扫码DEX门禁通过。POCO原8项具名方法已全部通过，包含在VIS-106最终17项组件／宿主回归及真实DNS 1项中；另有父列表／扩展页自然路线1项，最终共19/19，不累计早期批次。

首批浮框2项中提前取消1项失败，原始宽度922.293→908.378px，因外部关闭状态经过LaunchedEffect才反向；现由列表输入框同步冻结ScalarDialogMotion后驱动退场。最后的深浅遮罩／中途取消、IME错误保留、同回调双确认及关闭重建不重放均通过。原失败保留在初批目录。

POCO F2 Pro `31936bb6`／API36已按用户恢复授权继续验收。再次打开隔离参考包确认DNS仍为空；先前点击的是未滚出视口的Nameserver分组标题，没有留下覆写。此次滚动到实际可点击行，完整Flutter Nameserver输入路线已录30.777911秒／719帧，覆盖空值错误、输入、确认草稿、保存，并通过UI移除恢复空DNS。原版 `com.follow.clash` 未操作。

最终Motion/Test安装回拉SHA一致，已精确卸载；三份本轮录像和vis105临时XML均回拉验SHA后删除。系统旋转／字号／动画设置及原版安装信息保持，原1.yaml的SHA／大小／mtimeNs保持，未上传或复制到设备。真实DNS回归恢复自身原DNS／外观键，核心保持STOPPED。

最终证据见 [VIS-106接续](acceptance/parent-extension-continuity-poco-20261129.json)，原始构建和中断/失败保留在 `../acceptance-artifacts/list-input-continuity-poco-20261129/`。最终数据位于 `../acceptance-artifacts/parent-extension-continuity-poco-20261129/`。没有本轮性能采样，不宣称掉帧改善或逐帧一致。

## 接续顺序

1. 本组8项真机与完整参考输入路线已完成，参考残留和测试包已回收。
2. 父列表增删／最后分组退出、扩展三级独立滚动与正文双向转场已在VIS-106实现验收，见 [本组后续](parent-extension-continuity.md)。
3. 下一步补扩展三级页完整Flutter同态路线、标题栏同步运动及其余有内容面板精确布局，随后菜单性能；测速A/B/A仍独立，上游增强后排。玻璃默认关闭。

本组原8项具名真机方法（现均 **PASSED**）：

- `ListEntryMotionInstrumentedTest#entryAndEarlyCancelKeepScaleAndSingleScrimAcrossThemes`
- `ListEntryMotionInstrumentedTest#invalidImeKeepsInputAndRestoredClosingDoesNotReplayDraftCommit`
- `ProfileMoreEditorInstrumentedTest#vis056SnifferListDraftValidationReorderAndReceipt`
- `ProfileMoreEditorInstrumentedTest#vis057EntryToolbarAndQuickEditorAcrossThemes`
- `ProfileMoreEditorInstrumentedTest#vis058SearchEmptyAndEntryScrimAcrossThemes`
- `GlobalSettingsInstrumentedTest#dnsListDraftReorderQuickEditAndDiscard`
- `ResourceInputMotionInstrumentedTest#realToolsResourceInputsValidateSaveResetCancelAndReopenContinuously`
- `MainGlobalDnsNaturalInstrumentedTest#dnsNonEmptyEditorsPersistAndRestoreWithoutReplay`（需空 Motion 库及 `kclashDnsNaturalAcceptance=true`；另录自然帧，不与性能采样混用）
