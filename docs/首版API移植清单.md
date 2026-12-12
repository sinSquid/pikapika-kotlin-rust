# Android 首版 API 移植清单

对照[首版功能清单](首版功能清单.md)的 15 个验收项，需要移植 **10 条业务 API 和 1 类图片资源请求**。在线阅读与离线下载共用同一套章节和取图接口。业务接口已落地到仓库内的 [Rust 客户端](../core/src/lib.rs)。下表记录 2026-12-12 开发电脑上运行[联调程序](../core/examples/verify.rs)的结果。

## 请求与响应约定

- 业务 API 使用 HTTPS，已验证主机为 `picaapi.picacomic.com`。登录提交 JSON，账号放在 `email` 字段，允许使用普通账号名。后续请求的 `authorization` 直接使用返回的 token。
- 签名按 Go 客户端的请求构造移植：取最终发送的 URI（含已编码的查询串，去掉开头的斜杠），依次拼接 Unix 秒级时间、nonce、HTTP 方法和 API key，整体转小写后计算 HMAC-SHA256，以小写十六进制填入 `signature`。每个业务请求使用系统随机源生成 16 字节 nonce，编码成 32 位小写十六进制。签名和请求头使用同一值。版本、平台、内容类型及其他固定头以同一版本的实现为准。该组合已用于真实登录和读取。[Go 请求构造与请求头](https://github.com/niuhuan/pica-go/blob/2c208674152c3031862a6dd0b8b99bb45835f950/client.go#L30-L128)
- 同时检查 HTTP 状态和 JSON 业务字段 `code`，已验证成功值为 200。错误响应可含 `error`、`message`、`detail`。分页从 1 开始，分页对象含 `docs`、`page`、`pages`、`total`、`limit`。漫画 ID、章节 ID 都按字符串处理，取图用章节的整数 `order`。[Go 响应与分页结构](https://github.com/niuhuan/pica-go/blob/2c208674152c3031862a6dd0b8b99bb45835f950/dto.go)
- 原版 ARM64 核心库确认了登录的 POST 调用，以及搜索、章节、图片分页、收藏切换和收藏列表的路径或格式串。表中的响应字段以 Go DTO 为据；「实测」仅覆盖该行明确列出的行为。[原版 v1.8.30 安装包](https://github.com/ComicSparks/pikapika/releases/tag/v1.8.30)

## 业务接口

下表路径均相对业务主机。`{id}` 为漫画 ID，`{p}` 为 API 分页号。

| 功能 | 方法与路径 | 输入及首版读取的结果 | 验证范围 |
| --- | --- | --- | --- |
| 登录 | `POST /auth/sign-in` | JSON 对象含 `email`、`password`；读取 `data.token` | 真实登录并使用返回的 token 成功 |
| 读取资料／校验会话 | `GET /users/profile` | 读取 `data.user`，用户标识为 `_id` | 恢复有效 token 后核对用户 ID；无效 token 返回未授权。自然过期待测 |
| 分类目录 | `GET /categories` | `data.categories[]`；原版跳过 `isWeb=true` 的分类，取 `thumb` 显示封面，点选时将 `title` 作为列表参数 `c`；「全部」省略 `c` | 解析分类并以非 Web 分类名称请求列表成功 |
| 漫画列表与分类浏览 | `GET /comics?s={sort}&page={p}` | 分类筛选加 `c={分类名}` 并按查询参数编码；Go 另支持 `t` 标签、`a` 作者、`ca` 上传者、`ct` 汉化组。返回 `data.comics.docs[]`，含 `_id`、`title`、`author`、`thumb` | 无筛选的前两页和指定分类的第一页成功 |
| 关键词搜索 | `POST /comics/advanced-search?page={p}` | JSON 对象含 `keyword` 和 `sort`；限定分类时增加 `categories` 字符串数组。读取 `data.comics.docs[]`。列表可能缺少章节数、页数 | 普通搜索和限定分类搜索成功；另已核对搜索第二页非空且与第一页无重复 ID |
| 漫画详情 | `GET /comics/{id}` | `data.comic` 提供标题、作者、简介、封面、分类、标签、`isFavourite` 收藏状态及 `allowDownload` 字段 | 解析详情并核对漫画 ID，已读取收藏状态 |
| 章节目录 | `GET /comics/{id}/eps?page={p}` | `data.eps.docs[]` 中读取 `_id`、`title`、`order`；目录跨页时读至最后一页 | 取得用于取图的 order；另以多页目录核对第二页非空且与第一页无重复章节 ID |
| 章节图片列表 | `GET /comics/{id}/order/{order}/pages?page={p}` | 请求头 `image-quality` 支持 `original/high/medium/low`；按页、按响应顺序读取 `data.pages.docs[].media` 的 `fileServer` 和 `path`。API 分页号与读者看到的漫画页码分别处理 | 四档均已取图解码，并验证各档图片列表的第二页 |
| 切换账号收藏 | `POST /comics/{id}/favourite` | 无请求体；Go 读取 `data.action`，枚举为 `favourite`、`un_favourite`。原版界面把以 `un` 开头的结果视为已取消。写入不明时先核对详情和收藏列表，避免重复切换；原版详情一次回读曾滞后于列表 | 真实账号完成添加、回读、取消、再次回读，测试作品恢复为未收藏 |
| 账号收藏列表 | `GET /users/favourite?s={sort}&page={p}` | `data.comics.docs[]` 与漫画列表共用分页结构 | 最新、最旧两种排序返回相同的 19 个作品 ID；添加后可见，取消后全量 ID 集合恢复。当前账号只有一页，真实多页待测 |

排序值见 Go 枚举：`ua` 默认、`dd` 时间从新到旧、`da` 从旧到新、`ld` 按喜欢数、`vd` 按浏览数。原版账号收藏列表的排序菜单仅提供 `dd` 和 `da`。详情、章节和图片列表是三个独立请求。原版阅读页持续取图片列表直到当前 API 页达到总页数。[Go 接口实现](https://github.com/niuhuan/pica-go/blob/2c208674152c3031862a6dd0b8b99bb45835f950/client.go#L150-L409) · [Go 枚举](https://github.com/niuhuan/pica-go/blob/2c208674152c3031862a6dd0b8b99bb45835f950/enum.go) · [原版阅读器](https://github.com/ComicSparks/pikapika/blob/v1.8.30/lib/screens/ComicReaderScreen.dart#L51-L85)

原版启动时调用 Rust 的 `preLogin()`；其内部请求顺序未知。新客户端可用 `GET /users/profile` 检查已保存的 token。实测覆盖新建客户端并恢复 token 后读取资料；Android 冷启动和自然过期行为待测。[启动流程](https://github.com/ComicSparks/pikapika/blob/v1.8.30/lib/screens/InitScreen.dart#L363-L380) · [原版分类入口](https://github.com/ComicSparks/pikapika/blob/v1.8.30/lib/screens/CategoriesScreen.dart#L251-L296) · [收藏排序](https://github.com/ComicSparks/pikapika/blob/v1.8.30/lib/basic/enum/Sort.dart#L44-L54) · [收藏状态处理](https://github.com/ComicSparks/pikapika/blob/v1.8.30/lib/screens/components/ComicInfoCard.dart#L357-L367)

### 收藏写入的 nonce 对照

同一账号、漫画、方法、路径和空请求体，间隔约两秒依次发送三次请求。首次使用 nonce A 返回 `favourite`，收藏数从 19 变为 20。重复 A 仍返回 `favourite`，收藏数保持 20。改用新 nonce B 并重新签名，返回 `un_favourite`，收藏数恢复为 19。Go 客户端中仅改变 nonce 和相应签名即可重现差异。修复后的仓库客户端也已通过完整往返测试。[请求构造](../core/src/lib.rs) · [nonce 与签名](../core/src/sign.rs)

另在 Android 模拟器直接调用发布包的原版 ARM64 核心库，取消返回 `un_favourite`，作品从列表消失。原版详情在同一次读取仍显示已收藏，后续用独立客户端读回为未收藏。

## 封面与正文图片

`GET {fileServer}/static/{path}` 返回图片字节。拼接时处理边界斜杠，使用响应给出的图片主机。章节正文使用 `media`，漫画和分类封面使用 `thumb` 中的同类字段。图片客户端不发送业务 token，并支持 HTTPS 重定向。真实正文样本首次返回 301，跟随后获得 245,176 字节 JPEG，解码尺寸为 1280 × 1635。本轮仓库客户端另已解码 300 × 400 的封面；同一正文样本的原、低、中、高画质分别为 1280 × 1635、313 × 400、626 × 800、783 × 1000。[图片数据结构](https://github.com/niuhuan/pica-go/blob/2c208674152c3031862a6dd0b8b99bb45835f950/dto.go#L22-L27)

## 15 项功能覆盖核对

| 首版验收项 | 使用的远端能力 | Android 或 Rust 本地职责 |
| --- | --- | --- |
| 账号登录 | 登录 | 输入、错误提示与重试 |
| 保持会话 | 用户资料校验；失效后重新登录 | 保存和恢复 token，离线时保留下载入口 |
| 分类浏览 | 分类目录、带分类的漫画列表、封面取图 | 分类选择、分页与列表展示 |
| 关键词搜索 | 搜索、封面取图 | 查询输入、空结果和失败状态 |
| 漫画详情与章节 | 详情、章节目录、封面取图 | 汇总目录、选择章节 |
| 画质选择 | 章节图片列表的画质头 | 保存档位，下次加载使用 |
| 在线阅读 | 章节目录、图片分页、正文取图 | 有序展示、翻页、切换章节 |
| 阅读失败重试 | 重发失败的只读请求 | 保存阅读位置，区分列表失败与单图失败 |
| 历史与续读 | 在线恢复时复用章节和图片接口 | 存取漫画 ID、章节序号和章内页码；离线恢复走本地索引 |
| 添加与取消收藏 | 收藏切换、详情状态回读 | 避免重复触发，核实最终状态 |
| 账号收藏列表 | 收藏列表、封面取图 | 刷新、分页、打开详情 |
| 按章节下载 | 章节目录、图片分页、正文取图 | 章节选择、已有任务去重、追加、落盘 |
| 下载进度与重试 | 复用图片分页和正文取图 | 记录任务和完成状态，重试缺失图片 |
| 断网阅读 | 无 | 本地书架、章节索引、图片文件和阅读进度 |
| 删除下载 | 无 | 删除该作品的本地任务、索引和文件，保留账号收藏 |

覆盖核对未发现需要另行寻找的首版远端端点。token 自然过期和账号收藏跨页仍待验证。下载队列、进度持久化、断网冷启动等按功能清单做 Android 验收。原版扩展功能及明确排除项的边界沿用[首版功能清单](首版功能清单.md)。
