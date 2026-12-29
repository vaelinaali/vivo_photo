# 相册选取 Demo（仿微信 · vivo 原子隐私系统适配）

## 交付物

| 文件 | 说明 |
| --- | --- |
| `AlbumPickerDemo.apk` | 已签名 Release APK（2.6 MB），可直接安装 |
| `app/`、`build.gradle` 等 | 完整 Android 源码工程，可用 Android Studio 直接打开 |

包名 `com.demo.albumpicker`，minSdk 26，targetSdk 34，版本 1.3。视觉采用暖棕头图 + 奶油米白底 + 鼠尾草绿点缀的卡片式风格（大圆角卡片、胶囊标签、有机色块）。纯本地运行，**未申请 INTERNET 权限**。

## 功能

- 首页顶部为暖棕弧形头图 + 白色统计卡（显示当前空间可读图片数），下方是鼠尾草绿「从相册选取」大卡片。
- 首页「从相册选取」→ 申请相册权限 → 进入应用内相册选择页。
- 支持图片和视频混选（与微信一致：同一相册里图片、视频按时间混排，合计最多 9 项）：
  - 4 列方形网格缩略图，右上角圆圈选中，按选择顺序编号；视频缩略图左下角显示「▶ 时长」，相册封面若为视频也带 ▶ 标记；
  - 底部「预览」「完成(N)」；
  - 点击顶部「最近 ▾」滑出相册面板：首项「最近」，其后每个相册文件夹一行（封面、名称、张数），点击切换并刷新网格；
  - 相册可跨文件夹累积选择，取消选中后序号自动重排。
- 预览页：左右滑动、显示 `1/N`，可取消选择并把结果回传给选择器；图片全屏查看，视频显示封面 + 播放按钮，点击后播放，翻页或退出自动停止。
- 首页展示：3 列圆角网格展示已选图片/视频 + 序号角标（视频带播放图标），点击全屏预览，视频点击播放按钮即可播放（带进度条、可暂停拖动）；「重新选择」会把上次选择带入选择器；「清空」一键清除。
- 环境诊断卡片：设备、Android 版本、运行空间 `userId/uid`、权限状态、各存储卷读取数量、耗时、异常信息。
- 对比测试区：「系统相册」（`ACTION_GET_CONTENT`）和「系统照片选择器」（`ACTION_PICK_IMAGES`）两个按钮，用于复现和验证现象；卡片顶部有醒目说明：**两种方式均无法获取 vivo 隐私系统内的相册**（自建相册选择器与系统选择器在 vivo 隐私系统下均读不到隐私空间相册）。

## 为什么这样能兼容 vivo 原子隐私系统

1. **不调用系统选择器。** `ACTION_GET_CONTENT` / `ACTION_PICK_IMAGES` 由系统（主空间）的相册/文档界面处理；应用在隐私空间里运行时，拉起的是主空间的界面，看不到隐私空间里的照片/视频。
2. **自建选择器直接查询当前运行空间的 MediaStore。** 选择器在应用自己的进程里查询 `MediaStore.Images` 和 `MediaStore.Video`，并枚举全部外部存储卷（`external_primary`、SD 卡等），只使用 `content://` URI。真机实测结论：在 vivo 原子隐私系统里，自建查询与系统选择器**两种方式均无法获取隐私系统内的相册**——隐私空间相册对应用侧 MediaStore 查询同样不可见。Demo 的对比测试区已加醒目说明，相关按钮与诊断卡保留用于复现和验证。
3. **只用 `content://` URI，不碰文件路径。** 不读取已废弃的 `_data` 列，不调用 `BitmapFactory.decodeFile(path)`；缩略图优先走 `ContentResolver.loadThumbnail()`（图片和视频都支持），失败后图片降级为 `openInputStream` + `ImageDecoder`（API 28+）/ `BitmapFactory`（API 26~27），视频降级为 `MediaMetadataRetriever` 取帧。隐私空间里的文件路径往往被隔离或重定向，按路径读是很多应用选不到图、显示裂图的主要原因。
4. **Android 14「部分照片访问」适配。** 同时声明并申请 `READ_MEDIA_IMAGES` + `READ_MEDIA_VIDEO` + `READ_MEDIA_VISUAL_USER_SELECTED`；用户在系统弹窗选择「允许部分照片」时仍能进入选择器（只显示被授权的照片），信息条和空态里都提供重新选择/管理照片访问的入口。
5. **兼容多用户隔离。** 诊断卡片直接显示 `Process.myUid()/100000` 得到的 userId：vivo 隐私空间若采用独立用户隔离，移入后 userId 会大于 0；若仍是 0，说明该系统是按应用级虚拟化实现的，此时以实际读取到的图片数量为准。

## 真机验证步骤（vivo）

1. 安装：`adb install -r AlbumPickerDemo.apk`，或把 APK 发到手机点击安装（未知来源需允许）。
2. 主系统先打开「相册选取Demo」→ 点「从相册选择」→ 允许「照片和视频」→ 选择器应显示主系统相册，切换相册、多选、完成、首页展示正常。
3. 返回首页，记下诊断卡片里的图片数量和 userId。
4. 进入原子隐私系统 → 先把若干照片移入隐私系统相册 → 点「+」把「相册选取Demo」移入原子隐私系统。
5. 在原子隐私系统内打开「相册选取Demo」→ 授权「照片和视频」（建议先选「允许全部」，避免只选了几张）→ 点「从相册选择」：
   - 预期：按目前实测结论，应用内选择器与系统选择器两种方式均无法获取隐私系统内的相册；应用内选择器只显示当前空间对应用可见的媒体；
   - 对比：再点「系统相册」「系统照片选择器」，通常会看到主空间相册或选不到隐私照片；
   - 诊断卡片应显示隐私空间媒体库的数量（若 userId ≠ 0，说明是独立用户隔离）。
6. 若应用内选择器为空：
   - 看信息条权限状态：若是「部分可见」，点它 →「管理照片访问」，改为允许全部；
   - 看诊断卡片「存储卷」一栏是否有异常信息（如 `SecurityException`），把截图/报错内容发回来定位；
   - 空态里也可点「调用系统相册（备用）」验证系统通道是否可用。

## 已知边界（如实说明）

- **未在 vivo 真机上运行过**：当前构建机是无图形界面的 Linux 云主机，没有 vivo 真机，也没有条件跑模拟器。APK 已通过编译、`aapt2 dump badging` 清单校验、`apksigner verify` 签名校验；运行时行为需要你在真机上按上面步骤验证。
- 图片和视频合计最多 9 项（`MAX_SELECT` 常量，可改）；视频预览使用系统 `VideoView` + `MediaController`，只做播放/暂停/拖动，不含裁剪、压缩、转码。
- 系统选择器返回的 URI 通过 `ContentResolver.getType()` 判断图片/视频；首页已选列表的视频角标依赖该判断。
- 2024 年及更早版本的 OriginOS 原子隐私系统对第三方隐私应用也限制了隐私相册读取，这种情况应用侧无解，只能走系统相册或把照片移出；需要以你的机型和系统版本实测为准。
- 首页已选列表保存在内存中，进程被杀后清空（Demo 定位，未做持久化）。
- 系统选择器返回的 URI 依赖临时授权，只用于对比测试；正式产品应复制/保存自己的数据。
- 签名证书为 Demo 自签（`keystore/demo.jks`，alias `albumpicker`，store/key 密码 `123456`）。

## 构建

环境：JDK 17、Android SDK Platform 34、Build-Tools 34.0.0。

- Android Studio：直接打开本目录，Sync 后 Run。
- 命令行：`./gradlew assembleRelease`（Windows：`gradlew.bat assembleRelease`），产物在 `app/build/outputs/apk/release/app-release.apk`。

## 源码结构

```
app/src/main/java/com/demo/albumpicker/
  MainActivity.java        首页：权限申请、已选图片展示、系统选择器对比、环境诊断
  PickerActivity.java      仿微信相册选择器：网格多选、相册切换面板、预览/完成
  PreviewActivity.java     全屏预览（ViewPager2），可从选择器取消选择
  MediaRepository.java     直接查询 MediaStore，枚举存储卷并按 bucket 聚合相册
  ImageLoader.java         轻量图片加载：loadThumbnail → ImageDecoder/BitmapFactory 降级 + LruCache
  SelectedAdapter.java     首页已选网格适配器
  PermissionHelper.java    Android 12/13/14+ 权限申请与状态判断
  MediaItem.java / Album.java / Ui.java / ToastUtil.java
app/src/main/res/layout/   activity_main / activity_picker / activity_preview / item_photo / item_album / item_selected_photo
app/src/main/res/drawable/ 图标与按钮、徽标、圆角背景等
```"# vivo_photo" 
