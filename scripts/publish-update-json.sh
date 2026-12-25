#!/usr/bin/env bash
# 把公告 + release 摘要同步到阿里云静态目录（/var/www/mangahost）。
#
# 2026-12-22 用户要求：软件更新 JSON 放阿里云（国内直连稳定），GitHub 那份不删，
# 保证老版本仍能收到更新；新版本优先拉阿里云。
#
# 用法：GH_TOKEN=xxx ALIYUN_PASS=xxx ./scripts/publish-update-json.sh
set -euo pipefail

REPO=sxdhhh/mangahost
ALIYUN=root@8.163.55.49
ALIYUN_DIR=/var/www/mangahost
: "${GH_TOKEN:?GH_TOKEN required}"
: "${ALIYUN_PASS:?ALIYUN_PASS required}"

# 1) 拉 releases（含 prerelease，跳过 draft），取最近 30 条
curl -fsS -H "Authorization: token $GH_TOKEN" \
  "https://api.github.com/repos/$REPO/releases?per_page=30" \
  -o /tmp/gh_releases.json

# 2) 精简成 App 需要的字段（保持 GitHub releases 数组结构，parseLatestRelease 直接能解析）
python3 - <<'PY'
import json
raw = json.load(open('/tmp/gh_releases.json'))
out = []
for r in raw:
    if r.get('draft'):
        continue
    assets = []
    for a in r.get('assets', []):
        assets.append({
            'name': a.get('name'),
            'size': a.get('size', 0),
            'browser_download_url': a.get('browser_download_url'),
            'digest': a.get('digest', ''),
        })
    out.append({
        'tag_name': r.get('tag_name'),
        'name': r.get('name'),
        'body': r.get('body', ''),
        'html_url': r.get('html_url'),
        'prerelease': bool(r.get('prerelease')),
        'draft': bool(r.get('draft')),
        'published_at': r.get('published_at'),
        'assets': assets,
    })
json.dump(out, open('/tmp/releases.json', 'w'), ensure_ascii=False, indent=1)
print('releases:', len(out))
PY

# 3) 推阿里云
sshpass -p "$ALIYUN_PASS" scp -F /dev/null -o StrictHostKeyChecking=no \
  /tmp/releases.json "$ALIYUN:$ALIYUN_DIR/releases.json"
# 公告（仓库根 announcement.json）
if [ -f announcement.json ]; then
  sshpass -p "$ALIYUN_PASS" scp -F /dev/null -o StrictHostKeyChecking=no \
    announcement.json "$ALIYUN:$ALIYUN_DIR/announcement.json"
fi
sshpass -p "$ALIYUN_PASS" ssh -F /dev/null -o StrictHostKeyChecking=no \
  "$ALIYUN" "chmod 644 $ALIYUN_DIR/*.json && ls -l $ALIYUN_DIR"

# 仓库清单（仓库根 catalog.json）——App「仓库列表」从阿里云优先拉它
if [ -f catalog.json ]; then
  sshpass -p "$ALIYUN_PASS" scp -F /dev/null -o StrictHostKeyChecking=no \
    catalog.json "$ALIYUN:$ALIYUN_DIR/catalog.json"
  sshpass -p "$ALIYUN_PASS" ssh -F /dev/null -o StrictHostKeyChecking=no \
    "$ALIYUN" "chmod 644 $ALIYUN_DIR/catalog.json && ls -l $ALIYUN_DIR/catalog.json"
fi
