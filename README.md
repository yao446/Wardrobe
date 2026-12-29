<h1 align="center">云裳衣橱 · Wardrobe</h1>

<p align="center"><strong>每一件喜欢，都值得被好好记住。</strong></p>

云裳衣橱是一款 Android 收藏管理应用。你可以给汉服、Lolita、鞋子和娃娃分柜收纳，记下每笔定金和尾款，再打开实景衣柜，看看新裙子配哪双鞋。

## 界面预览

| 衣柜 | 定尾计划 | 实景 | 我的 |
| :---: | :---: | :---: | :---: |
| [<img src="docs/screenshots/wardrobe.jpg" width="210" alt="按衣柜浏览裙子的照片、价格和购买状态">](docs/screenshots/wardrobe.jpg) | [<img src="docs/screenshots/payment-plan.jpg" width="210" alt="按月查看待补计划、已付定金和剩余尾款">](docs/screenshots/payment-plan.jpg) | [<img src="docs/screenshots/scene.jpg" width="210" alt="双开门衣柜中的挂衣杆、鞋架、娃娃格和配饰抽屉">](docs/screenshots/scene.jpg) | [<img src="docs/screenshots/profile.jpg" width="210" alt="个人主页的收藏数量、待办、草稿箱和翻翻衣柜">](docs/screenshots/profile.jpg) |

点击任一截图可查看大图。

## 从预订到试搭

### 给一套衣服建一条记录

在「新建」里选好衣柜，添加照片、店铺、尺码和购买状态。一条记录可以包含多个部件，例如把吊带裙（JSK）、衬衫和裙撑记在一起。资料没填完，可以先存到草稿箱。

「衣柜」支持跨柜搜索，也可以按状态和款式筛选。想把常穿的衣服放在前面，回到单个衣柜，清除筛选并切换到默认排序，长按卡片即可拖动。

### 记下下一笔尾款

一件收藏可以按「全款」「定金 + 尾款」或「意向金 + 定金 + 尾款」记录付款。在「定尾计划」里，可以按月或按日查看待补款项。

- **日期待定**　已知尾款金额、还没收到补款日期时，先保留计划，等店铺通知后再补日期。
- **待完善计划**　已经付了定金、还没填写尾款时，参考金额暂不计入待补总额。

### 打开实景衣柜

打开 2.5D 双开门衣柜，左右滑动挂衣杆就能换一件衣服。比如，选 Lolita 衣柜作为主柜，再点「选来源」把鞋架切到 Lo 鞋柜。挑好裙子、鞋和发饰，点「试搭」就能看到它们放在一起的样子。

鞋架、娃娃格和抽屉可以分别选择来源衣柜。试搭只在本次实景中保留，不会移动原来的收藏。柜体可切换樱花粉、薄荷绿和胡桃木三种外观。

### 翻翻自己的收藏

「我的」把待入定、待发货、待收货和待补尾款放在一起。你可以按店铺回顾收藏、查看统计，也可以在「翻翻衣柜」里点「换一组」，看看许久没翻到的照片。

点头像或昵称就能编辑头像、昵称和签名。分享截图前，可以打开「隐藏金额」。

## 数据与图片

- 无需登录。收藏、照片、付款记录和个人资料保存在本机。应用没有内置云同步，Android 系统备份取决于设备和系统设置。
- 「识图添加」目前支持从相册选图、拍照和裁剪，商品信息需手动填写。
- 实景衣柜会在本机尝试去除简单背景。遇到复杂背景时，可能保留原图。

## 本地运行

项目使用 Kotlin、XML 布局、Material Components 和 Room，支持 Android 8.0（API 26）及以上版本。

1. 用 Android Studio 打开仓库根目录，安装 Android SDK Platform 36。
2. 使用 Android Studio 自带的 JDK 完成 Gradle 同步。
3. 选择 `app` 模块和设备，点击 **Run**。

也可以在项目根目录使用 Gradle Wrapper 构建调试包并运行单元测试。终端需要能找到 JDK。

**Windows PowerShell**

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

**macOS / Linux**

```sh
sh ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

调试包生成在 `app/build/outputs/apk/debug/app-debug.apk`。
