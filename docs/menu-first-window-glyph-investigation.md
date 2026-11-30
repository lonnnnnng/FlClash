# 菜单首次建窗：系统等待与二维码字形

KUI-VIS-110，2026-11-29，接续VIS-109；POCO F2 Pro／31936bb6／API36。玻璃默认关闭。本组仅诊断独立R8的真实MainActivity添加来源菜单，不启动核心/VPN，不操作Flutter原版。

## 新归因

新增 `perfetto_menu_add_window_chain.sql`，从首窗UI线程的 `Compose:onRemembered` 直接子Binder沿真实flow到 `system_server`，并要求对端存在 `wm.addWindow`，才将它归入加窗。它区分墙钟、Running与等待，不靠同时间猜测，不解码仅有数值的AIDL code。

VIS-108两份旧trace中，外层remembered10.303／10.833ms，应用Running仅2.546／2.995ms，等待7.482／7.720ms。同步Binder6.708／7.807ms，真实对端含createInputChannel、wmUpdateFocus、assignWindowLayers及SurfaceFlinger调用；仅见一次setView和一次first=true relayout。未发现重复建窗；首次relayout另发生在traversal内，不在remembered内。所有子链相互包含，不能相加成总耗时。

新增四个来源行的glyph resolve、icon compose、text compose标记。原实现两轮二维码首次解析0.828／1.271ms，图标组合0.133／0.188ms、文本0.121／0.255ms，确认字形首次构造占首行额外成本的较大部分。这不是整个70ms首窗的主因。

## 减负与对照

`AppGlyphs.qrCode` 三个7.2×7.2、半径2.2定位框原来各计算一次连续圆角路径。现在只生成一份原点形状，再复制独立Path并平移到三个原位置；路径对象不共享可变状态，六个内部细节仍沿原定义。没有预热窗口或提前访问字形，没有改图标形状／动画时长／焦点／移窗等待。

同标记诊断包按原实现两轮→修改后→原实现→修改后采样，每轮冷进程、空配置、20秒、8次开关，期间无录屏／Instrumentation／截图并发：

| 轮次 | 首窗UI墙钟 | 二维码首次解析 | 二维码整行组合 |
| --- | --- | --- | --- |
| 原实现1 | 73.824ms | 0.828ms | 1.793ms |
| 原实现2 | 71.789ms | 1.271ms | 2.773ms |
| 修改后1 | 63.612ms | 0.737ms | 1.715ms |
| 原实现3 | 70.095ms | 0.838ms | 1.780ms |
| 修改后2 | 72.205ms | 0.785ms | 1.775ms |

本轮局部解析低于穿插基线，但绝对差约0.05～0.10ms，整行变化很小，第二个修改后首窗仍更慢。**不据此宣称整体掉帧或首窗稳定改善。** 全局discarded依次99／101／103／105／107，来源仍未知；必要系统窗口成本也未消除。下一次应优先通用行/Popup组合、测量和绘制的独占成本，不继续把小图标当整窗主因。

## 验收

POCO `QrGlyphParityInstrumentedTest` 用旧三个独立框作为参照，深浅两色×24/40dp×0/.25/.5/.75/1填充20组合逐像素一致；与5项菜单拖入／回源／长列表／取消交互共6/6通过。634项App Motion JVM零失败。Motion/Test、Performance-R8、未签名Release-R8构建通过；Motion Lint0错误／12警告／1提示，Release0错误／11警告／1提示；Release扫码DEX通过。诊断标记在正式Release DEX中不存在，不引入正式计时开销。

原始trace、APK摘要、切片ID、失败历史和精确清理见[验收JSON](acceptance/menu-first-window-poco-20261129.json)；本地附件 `../acceptance-artifacts/menu-first-window-poco-20261129/`。本组无发布。测速A/B/A随后独立进行，服务检测与诊断增强继续按用户顺序推进。
