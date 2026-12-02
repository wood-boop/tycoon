# APK 签名（Android 层）

`keystore/st-launcher.jks` 是提交进仓库的**固定签名密钥**，让每次 CI 出的 APK 都能覆盖安装。

| 项 | 值 |
|---|---|
| keystore | `keystore/st-launcher.jks` |
| alias | `st-launcher` |
| storePassword / keyPassword | `semiconductor` |
| 算法 | RSA 2048，有效期 10000 天 |
| 证书 SHA-256 | `7E:5E:4D:17:54:9E:D9:24:65:9F:9E:AF:C5:CA:E9:CE:9A:BC:68:C3:CF:94:09:BC:15:DB:C4:5F:FF:21:74:47` |

## 为什么要提交

Android 只允许**同一签名**的 APK 覆盖安装。CI 每次换机、换 debug key 会导致用户必须先卸载旧版。
把 keystore 固定进仓库后，`assembleRelease` 出来的包永远可以覆盖升级，也才能让 App 内的自更新
（下载后交给系统安装器）真正生效。

## 风险与更稳的做法

提交 keystore 等于把签名权交给任何能读到仓库的人：他们可以签一个「同名同包」的假 APK 骗过系统。
个人自用可接受；如果要严一点，改成 GitHub Secrets：

```yaml
- name: Decode keystore
  run: echo "${{ secrets.KEYSTORE_B64 }}" | base64 -d > keystore/st-launcher.jks
```

然后 `app/build.gradle.kts` 里的密码改成读 `System.getenv("STORE_PASS")`，并把 `keystore/` 加进 `.gitignore`。

## 注意

- 这是 **APK 签名**，和清单签名（`~/.st-keys/private.pem`，Ed25519）是两套东西，别混。
- 换了 keystore 就必须改 `applicationId` 或让用户卸载重装。
