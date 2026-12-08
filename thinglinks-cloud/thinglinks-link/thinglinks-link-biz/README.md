# thinglinks-link-biz —— link 服务的业务核心

设备、产品与物模型、版本发布、OTA、证书、缓存的全部实现都在这个模块，共 17 个包、约 250 个类。

**业务说明不在这里，在 [link 服务 README](../README.md)。** 那份是权威版本：
子域一览在第 1.2 节、设备域第 3 节、产品与物模型第 4 节、OTA 第 5 节、命令通路第 6 节、
证书第 7 节、缓存层第 8 节、HLC 单调写第 11 节。本文件只补一处在那边一笔带过、
但改动时容易选错的东西。

---

## utils/x509 —— 三套证书生成 API 并存

[X509Util](src/main/java/com/mqttsnet/thinglinks/utils/x509/X509Util.java) 用来签发
`X509V3` 证书与 `X509v2` CRL。同一件事它给了三种实现，由 `generateRootCert` /
`generateUserCert` 的第一个入参 `api` 选：

| `api` | 实现 | 用不用 |
| --- | --- | --- |
| 1 | `X509V3CertificateGenerator` | 已废弃，但仍可用；只为兼容旧调用留着 |
| 2 | `X509v3CertificateBuilder` | 不推荐：DN 走 `X500Name`，格式与另外两条不一致 |
| 3 | `JcaX509v3CertificateBuilder` | **推荐**，是 2 的扩展 |

新代码一律传 `3`。三条分支签出来的证书在链路上都验得过，选错不会报错，
差别落在 DN 的写法上 —— 表现是证书签出来了、但按主题项去匹配时对不上。

CRL 由 `generateCRLCert(caPrivateKey, serials)` 生成，只有 `JcaX509v2CRLBuilder` 一条路，
没有上面这种分叉。

同目录下另有 [MqttCertGenerator](src/main/java/com/mqttsnet/thinglinks/utils/x509/MqttCertGenerator.java)
（签 MQTT 设备证书）与 [CertSerialNumberUtil](src/main/java/com/mqttsnet/thinglinks/utils/x509/CertSerialNumberUtil.java)（序列号）。
证书的业务生命周期（签发 / 撤销 / 影响面分析 / SSL 测试）在 `cacert/` 包，见 [link README 第 7 节](../README.md#7-证书-cacert)。
