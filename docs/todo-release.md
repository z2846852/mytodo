# My Todo 安装包发布与验收

- 应用 id：com.z2846852.mytodo。与 My Think (com.z2846852.mysoul) 并存，独立应用数据和持续签名。不要先卸载 My Think；不复制任何 My Think 的签名或用户数据。
- 发布产物：MyTodo-release.apk 和 MyTodo-updates.json，可选差分。固定下载入口：https://github.com/z2846852/mytodo/releases/latest/download/MyTodo-release.apk 。第一次正式发布没有差分是正常的。
- 仓库管理员应在可信的本机生成、备份长期保存的独立 PKCS12，别名 mytodo，信任密码与签名密码相同；动作仓库 Secrets 分别存 MYTODO_KEYSTORE_B64、MYTODO_KEY_PASSWORD，动作仓库 Variables 存其公开证书 SHA-256 (MYTODO_SIGNER_SHA256)。严禁把密钥、口令、Base64 或真实用户数据粘贴到聊天、代码、Git 或日志。没有签名就不会发布，测试构建不使用生产密钥。
- GitHub Actions 并行运行构建签名与质量检查，正式发布任务需要同一源码 SHA 的两项任务均成功，QA 分支只运行质量检查。同一源码 SHA 的两个结果均成功、发布页有完整 APK 与清单、包名和签名匹配，才算验收。首次安装用合成数据检查心愿/待办、茧房、TXT 目录刷新、只读深度盘点与 LAN 配对/备份。用旧 Think 与新 Think+Todo 的同一组测试数据验证可恢复、无重复备份或删除。测试没覆盖的 vivo 或 Windows 电脑行为应明确说明；两应用同装不代表已迁移 Android 私有数据。

- 独立 quality 流程可以产生短期 MyTodo-QA-ONLY 工件，使用测试签名，应用 id 为 com.z2846852.mytodo.qa，只用于合成数据试装，不是正式 Release，也不会拦截正式包安装。不要拿它代替真机迁移验收。

- 正式包和上个正式包都用 Android SDK 的 ApkVerifier 验签并核对同一张固定证书，不解析命令输出。实际使用的 v1、v2、v3 和 v3.1 签名都必须指向同一张证书；多证书或验签错误一律不发布。QA 用每轮单独生成的短期试装密钥签独立包，验证正确指纹通过、错误指纹和损坏文件拒绝；不会读正式密钥。

- My Plan 一键配置模式：App 先在指定的 My Todo 仓库写入一份完整的新签名 Secret，确认成功后再启用绑定变量。不要同时设置旧固定凭据与新绑定。发布门禁只在该仓库 main 运行，先核对仓库唯一编号、绑定格式和配置完整性，再读取对应签名；正式包仍需同一签名证书和同提交的 QA 通过。测试只使用本轮临时证书。
