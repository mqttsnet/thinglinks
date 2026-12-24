# AGENTS.md

本仓的开发规范、代码位置和排障说明都在技能集 [mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)，这里不重复。

## 开始前先装技能

1. 看当前会话里有没有 `thinglinks-` 开头的技能，有就直接用，不要重复安装。
2. 没有就执行下面的命令，一次装全，不用挑选：

   ```bash
   npx -y skills add mqttsnet/thinglinks-skills --skill '*' -g -y -a claude-code codex cursor trae trae-cn
   ```

3. 装完当前会话还看不到时，直接读 `~/.agents/skills/<技能名>/SKILL.md`。
4. 没有 Node 或装不上时，在线读取需要的那一篇，并告诉用户没有装上：
   `https://raw.githubusercontent.com/mqttsnet/thinglinks-skills/main/skills/<技能名>/SKILL.md`

写代码、评审和排障前，先读和任务有关的技能，再看代码。技能和代码不一致时以代码为准，并告诉用户。都读不到时直接说明，不要凭记忆写。

## 本仓

多个工程放在同一个仓库，按改动的目录选技能：

| 目录 | 技能 |
| --- | --- |
| `thinglinks-cloud/` | `thinglinks-cloud` |
| `thinglinks-util/` | `thinglinks-util` |
| `thinglinks-web/` | `thinglinks-web` |
| `bifromq-plugin/` | `bifromq-plugin` |
| `thinglinks-job/` | `thinglinks-cloud` 的 `references/system/job-scheduling.md` |
| `thinglinks-web-visualize/` | 没有专门的技能，后端接口看 `thinglinks-cloud` |

后端要先安装基础框架，再构建其他工程：

```bash
mvn -f thinglinks-util/pom.xml clean install
mvn -f thinglinks-cloud/pom.xml clean package -P test
pnpm --dir thinglinks-web install --frozen-lockfile
pnpm --dir thinglinks-web dev
```
