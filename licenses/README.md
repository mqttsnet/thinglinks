# Component licenses

The root [Apache License 2.0](../LICENSE) covers project-owned code offered under it. Copyright remains with MqttsNet and the respective contributors and upstream rights holders. Preserve relevant file headers, mark changed files and include applicable license texts and notices when distributing.

自有代码中采用 Apache License 2.0 的部分可以商用、白标和提供收费服务。Job 和 Util 内的 XXL-JOB 核心采用 GPLv3。Web 随附的播放器、编辑器和大屏素材依各自声明分发。交付时按实际包含的组件核对下表。商用场景与归属示例见[商业使用说明](../LICENSE-COMMERCIAL)。

| Component | License and redistribution information |
| --- | --- |
| [Cloud](../thinglinks-cloud), [Web](../thinglinks-web), [visualization](../thinglinks-web-visualize), [BifroMQ plugins](../bifromq-plugin) | Apache-2.0 for project-owned code. Bundled libraries, frontend assets, drivers, upstream files and service terms apply separately. |
| [Web assets](../thinglinks-web/public/licenses/NOTICE.txt) and [visualization assets](../thinglinks-web-visualize/public/licenses/NOTICE.txt) | The bundled Jessibuca player is GPLv3 and TinyMCE 5.10.9 is LGPL 2.1. Vben and GoView retain their MIT notices. Production builds include a list of bundled packages and their notices. Keep provider attribution on maps. |
| [Util](../thinglinks-util) | Apache-2.0 for project-owned modules. See [Util NOTICE](../thinglinks-util/NOTICE) and individual file headers. |
| [Job](../thinglinks-job/LICENSE), [XXL-JOB core in Util](../thinglinks-util/thinglinks-xxl-job-core/LICENSE) | GPLv3, derived from XXL-JOB. Retain the original notices. Job also bundles web assets including AdminLTE, CKEditor and Font Awesome under their respective terms. When conveying covered binaries, make their corresponding source, local changes and required build materials available under the GPL. The Cloud base and IoT executors consume this core; review the actual executables and images being shipped. |
| TDengine, BifroMQ and SLF4J | The [TDengine server license](tdengine-license.txt), [BifroMQ license](bifromq-license.txt) and [SLF4J license](slf4j-license.txt) document distinct upstream components. Determine the license of the actual driver, server or plugin included in a distribution. |

For the corresponding source of an official build, use the Git tag matching that build. Redistributors of modified binaries should provide the matching modified source where required. Keep third-party notices with the assets or distribution. The code license grants no official endorsement. See [commercial use](../LICENSE-COMMERCIAL), [brand usage](../TRADEMARKS.md) and [project attribution](../NOTICE).
