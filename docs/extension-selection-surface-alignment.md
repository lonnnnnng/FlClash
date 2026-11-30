# 扩展规则选择标记、分组表面与相邻面板

KUI-VIS-109，2026-11-29。基线为已发布0.1.25后的记录提交 `0b367263`。本组使用POCO F2 Pro `31936bb6`／API36；玻璃默认关闭。核心、原始配置、业务保存协议和上游脚本／规则组合模型不变。

## 实现与来源

固定Flutter `deba70d80d2af509171f9c6465de9d14719f0399` 的 `lib/views/profiles/extend/added_rules.dart`／`lib/features/form/rule.dart`，Prism `cae9a43572bddb9b20b9350ef7fde3f434a758c7` 的 `list_selected.dart`／`checkbox.dart`／`selection_mark.dart` 为源码参照。沿用 `app-style-design` 的FlClash风格和已有Compose组件，不引入Flutter运行时。

- 配置规则和扩展全局规则编辑页由左侧方框改为右侧18dp圆标，保留48dp独立触点。空心描边、primary实心与onPrimary勾线用150ms easeOut过渡；路径随尺寸缓存，进度只在绘制阶段读取。批选不把整行填成主题色，普通平台按压／焦点反馈仍保留。
- 没有选中项时点正文编辑；已有批选时点正文切换选择，与Flutter `isEditing`一致。圆标始终独立选择；系统返回先清批选，原保存回执、隐藏选择、失败重试和稳定规则ID保持。
- 规则列表与全局控制列表加入26dp连续分组表面、内缩细分隔线，移除规则之间的12dp空隙。双行规则最小56dp，内容仍可扩展。拖动阈值从硬编码76dp改为该行实际测量高度，保留上下移动按钮和原提交路径。
- 目标选择器使用同组表面，当前项才显示24dp primary勾；“跟随配置”作为可选行参与同一列表。预设面板同样使用26dp组角、选中才出现的勾与内缩分隔线，保留规则集合和多选确认行为。

本地明确保留：扩展排序需先打开排序模式并带上下按钮；默认目标选择仍为整页；规则表单策略选择仍打开目标页。最新Flutter分别使用直接重排、SelectionSheet和锚定Popup，后两者的容器结构不在本组修改。页面水平边距和目标行最小56dp沿用Kotlin规范，不能把它们称为当前Prism全部尺寸一致；Android系统等宽字体也不是JetBrainsMono的逐字形还原。

## 完整参考运行

POCO上使用用户已确认声明的完整隔离参考包 `com.lonnnnnng.kclash.reference.full.dev`（0.9.3/code2026110401），原版 `com.follow.clash` 未操作。通过真实ACTION_OPEN_DOCUMENT导入原 `1.yaml` 的字节一致临时副本 `vis109-original.yaml`，仅给该临时配置加入QUIC／STUN两条预设。

完整录像52.964433秒／419帧：两条非空规则→圆标选择第一条→正文追加第二条→Back清选择→目标选择DIRECT→重开恢复跟随配置→预设选中后取消→返回。checked节点实际观察到两项选中，未用静态截图替代动作。结束通过UI删除临时FILE配置，连同该配置附加规则一起回收；原空配置状态已确认，全局规则未修改。没有启动VPN；隔离包SAFE_MODE不等同于核心从未初始化。

旧运行包来源为 `be847366`／Prism `63450c0`，组角24dp、部分内距与最新源码26dp不同。旧包验证选择语义与实际面板路线，不能证明最新Flutter整页或逐帧完全一致。

## 验收与边界

构建和具名用例以[验收JSON](acceptance/extension-selection-poco-20261129.json)为准；原始附件位于 `../acceptance-artifacts/extension-selection-poco-20261129/`。新增测试检查圆标右侧位置、连续行几何、选中中性底色、正文切换选择／恢复编辑、重建保留批选、实际行高拖动与目标单选标记。原有20项扩展回归覆盖搜索／IME、批删、失败保存、防重放和三级转场。最终20＋扩展深浅自然1＋真实MainActivity规则1共22/22，73张Kotlin PNG完整性核验和关键目视通过。634项App Motion JVM零失败／错误／跳过；Motion/Test和未签名Release-R8构建通过，双Lint各0错误／12警告／1提示，Release ML Kit DEX通过。扩展自然录像52.425256秒／1489帧，真实主页面规则路线48.561411秒／1292帧，均PTS递增；后者验证实际Room保存／Activity重建／原偏好恢复。组件测试包到最终test3只改自然驱动，生产源码和20个组件方法保持。

自然路线首次在目标入口定位处因测试假设文字节点自身可点击失败，记录 `extension-natural/` 保留。生产入口的组件点击测试已通过；驱动改为按真实文字bounds注入触摸，不修改产品逻辑以迁就测试。首次真实主页面路线另被通知权限弹窗阻挡，未进入规则页；处理独立Motion权限后相同路线通过，原失败留档。

两个测试包和7个设备文件均核SHA精确清理，原1.yaml的摘要／大小／mtime、两Flutter安装信息和系统设置保持。

本组不重跑网络／内核、测速或菜单Perfetto，不产生新的菜单性能收益结论。后续按用户顺序集中处理首次建窗，再单独测速A/B/A，随后服务检测和诊断增强。没有发布新版本。
