# 一次性迁移核对

1. 原 My Soul 的最后已验证版本为 0.1.116；不卸载旧应用。
2. 在有 My Soul 读取及 My Think Secrets 写权限的 GitHub CLI 中运行 `bash scripts/migrate-signing-from-soul.sh`。脚本只把固定私有标签里的原签名迁入 My Think 的加密 Secrets，不打开日志或输出值。禁止把密钥提交本仓。
3. 在 My Think Actions 手动运行「My Think APK build」。工作流核对 0.1.116 APK 的真实签名证书、包名、递增版本和名称，失败不发布。
4. 在 My Think Releases 下载完整 APK 覆盖，不要卸载。确认还看到本机日记及原设置，检查更新显示的是 My Think 仓库版本。确认后旧 My Soul 只保留历史发布，不再出新版。
