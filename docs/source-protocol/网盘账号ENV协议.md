# 网盘账号 ENV 协议

用户在 Koreplay「设置 → 网盘账号」里登录一次各网盘，源通过 `ENV` 读取这些登录信息，不再每个源单独填 cookie/token。键名与 drpy-node 一致，为 drpy / 映匣写的源可直接使用。

## 读取

JavaScript（Node 包、JS 爬虫）：

```js
const cookie = ENV.get('quark_cookie');
const token = ENV.get('my_site_token', 'none'); // 第二个参数为缺省值
```

Python 爬虫：`self.env.get('quark_cookie')`，或 `self.cloudDrive.quarkCookie`（字段与映匣一致）。JS 爬虫（QuickJS）同样用全局 `ENV`。

## 网盘键

| 键 | 网盘 | 源可续期回写 |
| --- | --- | --- |
| `quark_cookie` | 夸克 | 是（同 `__pus`） |
| `quark_service_ticket` | 夸克 service_ticket | 否 |
| `uc_cookie` | UC | 是（同 `__pus`） |
| `uc_token` | UC token | 否 |
| `ali_token` | 阿里云盘（refresh_token） | 否 |
| `baidu_cookie` | 百度网盘 | 是（同 `BDUSS`） |
| `pan115_cookie` | 115 网盘 | 是（同 `UID`） |
| `tianyi_token` | 天翼云盘 | 否 |
| `pan123_token` | 123 云盘 | 否 |
| `yun139_authorization` | 移动云盘 | 否 |
| `quark_tv_token` | 夸克 TV 登录（原画，OAuth JSON） | 否 |
| `uc_tv_token` | UC TV 登录（原画，OAuth JSON） | 否 |

## 授权语义

- 授权按**订阅**粒度。源第一次读取某网盘键、且用户尚未决定时，本次读取返回空（或缺省值），Koreplay 弹窗询问用户；允许后重新打开源，凭证随源启动下发。整个订阅只问一次，答案记住，可在「设置 → 网盘账号」撤销。
- 用户拒绝、或账号中心没有该网盘登录时，读取返回空，不弹窗。
- 只读你需要的键：每个未决定的网盘键都可能触发一次弹窗。
- 读到空值时请给出明确提示（如「请在 设置 → 网盘账号 登录夸克并允许本订阅」），不要拿空 cookie 去请求网盘。
- 不要把空结果缓存到跨越源生命周期的位置（文件、local），否则授权后重试仍读到空。

## 续期回写

```js
ENV.set('quark_cookie', renewedCookie);
```

- 仅上表标注可续期的键会被接受，且新 cookie 必须与账号中心保存的是**同一账号**（身份字段相同），否则丢弃。
- `ENV.set` 非网盘键目前丢弃（私有存储后续期），与账号键隔离。
- TV token 只读，不可续期改写。

## 安全约定（宿主侧）

- 凭证以 Android Keystore 密钥加密保存在本机，不随备份/同步导出，日志脱敏。
- 只有被授权的订阅能读到对应网盘凭证；撤销后下次启动不再下发。
- JAR 爬虫不走 ENV；TV token 种入插件目录 `external/TVBox/uc_token.txt` / `quark_token.txt`（后续期）。
