# thinglinks Job 数据库脚本

本目录保存 `thinglinks_job` 数据库的初始化脚本和后续增量脚本。

```text
mysql/
├── README.md
├── baseline/
│   └── thinglinks_job.sql
└── migration/
    ├── README.md
    ├── V0001__sync_thinglinks_job_definitions.sql
    └── V0002__upgrade_scheduler_schema.sql
```

## 初始化数据库

`baseline/thinglinks_job.sql` 是完整初始化脚本，适用于 MySQL 8.0 及以上版本。初始化任务默认保持停止，IoT 执行器使用自动注册模式。

基线中的 `admin` 账号不包含固定初始密码。下面的命令会交互读取两次新密码，只将密码的 SHA-256 值写入临时 SQL，然后完成数据库创建和导入：

```bash
(
  set -eu
  REPO_ROOT="$(git rev-parse --show-toplevel)"
  BASELINE_SQL="$REPO_ROOT/thinglinks-job/docs/db/mysql/baseline/thinglinks_job.sql"
  TEMP_SQL="$(mktemp "${TMPDIR:-/tmp}/thinglinks-job-baseline.XXXXXX")"
  cleanup_job_database_init() {
    stty echo 2>/dev/null || true
    rm -f "$TEMP_SQL"
  }
  trap cleanup_job_database_init EXIT HUP INT TERM
  printf '请输入 Job 管理员初始密码（12 至 20 个字符）：'
  stty -echo
  IFS= read -r JOB_ADMIN_PASSWORD
  printf '\n请再次输入 Job 管理员初始密码：'
  IFS= read -r JOB_ADMIN_PASSWORD_CONFIRM
  stty echo
  printf '\n'
  if [ "${#JOB_ADMIN_PASSWORD}" -lt 12 ] || [ "${#JOB_ADMIN_PASSWORD}" -gt 20 ]; then
    printf '管理员初始密码长度应为 12 至 20 个字符。\n' >&2
    exit 1
  fi
  if [ "$JOB_ADMIN_PASSWORD" != "$JOB_ADMIN_PASSWORD_CONFIRM" ]; then
    printf '两次输入的管理员初始密码不一致。\n' >&2
    exit 1
  fi
  JOB_ADMIN_PASSWORD_SHA256="$(printf '%s' "$JOB_ADMIN_PASSWORD" | openssl dgst -sha256 -r | awk '{print $1}')"
  if ! printf '%s\n' "$JOB_ADMIN_PASSWORD_SHA256" | grep -Eq '^[0-9a-fA-F]{64}$'; then
    printf '无法生成管理员初始密码摘要，请确认已安装 OpenSSL。\n' >&2
    exit 1
  fi
  PLACEHOLDER_COUNT="$(grep -c '__XXL_JOB_ADMIN_PASSWORD_SHA256__' "$BASELINE_SQL" || true)"
  if [ "$PLACEHOLDER_COUNT" -ne 1 ]; then
    printf '数据库基线中的管理员密码占位符数量不正确。\n' >&2
    exit 1
  fi
  sed "s/__XXL_JOB_ADMIN_PASSWORD_SHA256__/$JOB_ADMIN_PASSWORD_SHA256/g" "$BASELINE_SQL" > "$TEMP_SQL"
  JOB_ADMIN_PASSWORD=''
  JOB_ADMIN_PASSWORD_CONFIRM=''
  mysql -u root -p -e "CREATE DATABASE thinglinks_job CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;"
  mysql -u root -p thinglinks_job < "$TEMP_SQL"
)
```

直接导入未替换占位符的基线不会产生可登录的默认密码。初始化完成后，在 Job 管理后台按实际环境核对执行器和任务，再逐项启用需要运行的任务。

## 增量升级

后续 DDL 或必要的数据调整统一放在 `migration/`，具体命名和注意事项见 [增量脚本说明](migration/README.md)。从旧版本升级前停止调度中心和执行器，备份数据库。按顺序执行尚未应用的脚本。

```bash
REPO_ROOT="$(git rev-parse --show-toplevel)"
mysql -u root -p thinglinks_job < "$REPO_ROOT/thinglinks-job/docs/db/mysql/migration/V0001__sync_thinglinks_job_definitions.sql"
mysql -u root -p thinglinks_job < "$REPO_ROOT/thinglinks-job/docs/db/mysql/migration/V0002__upgrade_scheduler_schema.sql"
```

`V0001` 只补齐缺失任务并让新增任务保持停止；已有合法任务的自定义启停状态、调度表达式和管理员密码不会被覆盖。

`V0002` 为 XXL-JOB 3.4.2 扩容字段并新增登录令牌字段。已有 SHA-256 账号、任务和执行器配置会保留。旧版 MD5 账号会失效，管理员需要为每个账号分别设置独立密码。执行 `SELECT id, username FROM xxl_job_user WHERE password = '!reset-required!';` 可列出需要恢复的账号。

为每个待恢复账号运行以下命令。命令检查账号 ID 和摘要格式，更新指定账号并清除旧会话。在安全渠道单独交付新密码。

```bash
(
  set -eu
  read -r -p '账号 ID: ' job_user_id
  [[ "$job_user_id" =~ ^[1-9][0-9]*$ ]] || exit 1
  read -r -s -p '为此账号输入新密码（12 至 20 个字符）: ' job_password
  printf '\n'
  [[ ${#job_password} -ge 12 && ${#job_password} -le 20 ]] || exit 1
  read -r -s -p '再次输入新密码: ' job_password_check
  printf '\n'
  [[ "$job_password" == "$job_password_check" ]] || exit 1
  digest="$(printf '%s' "$job_password" | openssl dgst -sha256 -r | awk '{print $1}')"
  unset job_password job_password_check
  [[ "$digest" =~ ^[0-9a-f]{64}$ ]] || exit 1
  mysql -u root -p thinglinks_job <<SQL
UPDATE xxl_job_user SET password='$digest', token=NULL
WHERE id=$job_user_id AND password='!reset-required!';
SELECT ROW_COUNT() AS accounts_reset;
SQL
)
```

更新数量应为 1。恢复失败时保留调度中心停机状态，使用升级前备份恢复数据库，并启动对应的旧版应用。

## 需要注意

- 初始化脚本包含 `DROP TABLE IF EXISTS`，只能用于新建数据库或确认允许清空的数据库。
- 已有数据库升级前必须备份，只执行尚未执行的增量脚本。
- 基线包含初始化任务和管理员账号，上线前应核对任务启停状态、执行器注册结果和管理员密码。
- SQL 文件中不要保存数据库地址、账号密码或环境数据。
