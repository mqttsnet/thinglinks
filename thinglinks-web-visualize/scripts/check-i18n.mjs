#!/usr/bin/env node
/**
 * 界面多语言检查。
 *
 * 用法：
 *   node scripts/check-i18n.mjs                     检查全部
 *   node scripts/check-i18n.mjs views/edit          只看路径里包含这些文字的问题
 *   node scripts/check-i18n.mjs --json out.json     把问题写成 JSON
 *
 * 检查内容：
 *   1. 三种语言的键一致；
 *   2. 英文语言包里没有中文，也没有直接拿键名当翻译；
 *   3. 代码里 t('…') 用到的键都存在；
 *   4. 页面里没有写死的中文。
 *
 * 确实要保留的中文，在同一行或上一行写注释 i18n-ignore。
 */
import fs from 'node:fs'
import path from 'node:path'
import vm from 'node:vm'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'

const ROOT = process.env.I18N_ROOT || path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const require = createRequire(path.join(ROOT, 'package.json'))
const ts = require('typescript')
const sfc = require('@vue/compiler-sfc')

const SRC = path.join(ROOT, 'src')
const LANG = path.join(SRC, 'i18n')
const BASE = 'zh'
const OTHERS = ['en', 'ja']
const HAN = /[\u3400-\u9fff]/
// 语言包本身和类型声明不检查；api/mock 是接口示例数据，不是界面文字
const SKIP = [/^i18n\//, /^api\/mock\//, /\.d\.ts$/]

const args = process.argv.slice(2)
const option = name => {
  const i = args.indexOf(name)
  return i < 0 ? undefined : args.splice(i, 2)[1]
}
const jsonFile = option('--json')
const filters = args.flatMap(a => a.split(/\s+/)).filter(Boolean)

const problems = []
const report = (type, where, detail) => problems.push({ type, where, detail })

const walk = (dir, re) =>
  fs.readdirSync(dir, { withFileTypes: true }).flatMap(e => {
    const p = path.join(dir, e.name)
    if (e.isDirectory()) return walk(p, re)
    return re.test(e.name) ? [p] : []
  })

// ---- 语言包 ----
function loadPack(file) {
  const js = ts.transpileModule(fs.readFileSync(file, 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 }
  }).outputText
  const box = {
    exports: {},
    module: { exports: {} },
    require: id => (id.startsWith('.') ? { default: loadPack(path.join(path.dirname(file), `${id}.ts`)) } : {})
  }
  box.exports = box.module.exports
  vm.runInNewContext(js, box, { timeout: 2000, filename: file })
  return box.module.exports.default
}

function flatten(value, prefix, out) {
  if (Array.isArray(value)) value.forEach((v, i) => flatten(v, `${prefix}[${i}]`, out))
  else if (value && typeof value === 'object')
    for (const [k, v] of Object.entries(value)) flatten(v, prefix ? `${prefix}.${k}` : k, out)
  else out[prefix] = value
  return out
}

// 每种语言的 index.ts 汇总了全部分包
const loadLanguage = lang => flatten(loadPack(path.join(LANG, lang, 'index.ts')), '', {})

const packs = Object.fromEntries([BASE, ...OTHERS].map(l => [l, loadLanguage(l)]))
const base = packs[BASE]
for (const lang of OTHERS) {
  const pack = packs[lang]
  for (const k of Object.keys(base)) if (!(k in pack)) report('缺少翻译', `${lang}: ${k}`, base[k])
  for (const k of Object.keys(pack)) if (!(k in base)) report('多余的键', `${lang}: ${k}`, pack[k])
}
for (const [k, v] of Object.entries(packs.en)) {
  if (typeof v !== 'string') continue
  if (HAN.test(v)) report('英文里有中文', k, v)
  const last = k.split('.').pop()
  if (HAN.test(String(base[k] ?? '')) && v === last && /^[a-z]/.test(v)) report('拿键名当翻译', k, `${base[k]} → ${v}`)
}

// ---- 源代码 ----
const known = new Set()
for (const k of Object.keys(base)) {
  known.add(k)
  // 允许 t('a.b') 取数组或对象
  let p = k
  while (/[.[]/.test(p)) {
    p = p.replace(/(\.[^.[]*|\[\d+\])$/, '')
    if (!p || known.has(p)) break
    known.add(p)
  }
}

// 兼容 t / $t / i18n.global.t / window['$t']
const isT = e =>
  ts.isIdentifier(e)
    ? /^(t|\$t)$/.test(e.text)
    : ts.isPropertyAccessExpression(e)
    ? /^(t|\$t)$/.test(e.name.text)
    : ts.isElementAccessExpression(e) &&
      ts.isStringLiteralLike(e.argumentExpression) &&
      e.argumentExpression.text === '$t'

function scan(code, rel, offset, kind, lines) {
  const sf = ts.createSourceFile(rel, code, ts.ScriptTarget.Latest, true, kind)
  const visit = node => {
    if (ts.isCallExpression(node)) {
      const callee = node.expression
      if (isT(callee)) {
        const a = node.arguments[0]
        if (a && ts.isStringLiteralLike(a) && a.text && !known.has(a.text)) {
          const line = sf.getLineAndCharacterOfPosition(a.getStart()).line + offset + 1
          if ((HAN.test(a.text) || a.text.includes('.')) && !ignored(lines, line)) report('键不存在', `${rel}:${line}`, a.text)
        }
        node.arguments.slice(1).forEach(visit)
        return
      }
      if (/^console\b/.test(callee.getText(sf))) return
    }
    // 组件名称只在内部使用
    if (ts.isPropertyAssignment(node) && node.name.getText(sf) === 'name') {
      const call = node.parent?.parent
      if (call && ts.isCallExpression(call) && /^define(Options|Component)$/.test(call.expression.getText(sf))) return
      if (node.parent && ts.isExportAssignment(node.parent.parent)) return
    }
    if (ts.isImportDeclaration(node)) return
    const text =
      ts.isStringLiteralLike(node) ||
      ts.isJsxText(node) ||
      ts.isTemplateHead(node) ||
      ts.isTemplateMiddle(node) ||
      ts.isTemplateTail(node)
        ? node.text
        : null
    if (text && HAN.test(text)) {
      const at = ts.isJsxText(node) ? node.getStart() : node.getStart(sf)
      const line = sf.getLineAndCharacterOfPosition(at).line + offset + 1
      if (!ignored(lines, line)) report('写死的中文', `${rel}:${line}`, text.trim().replace(/\s+/g, ' ').slice(0, 100))
    }
    ts.forEachChild(node, visit)
  }
  visit(sf)
}

const ignored = (lines, line) => /i18n-ignore/.test(lines[line - 1] || '') || /i18n-ignore/.test(lines[line - 2] || '')

function scanTemplate(node, rel, lines) {
  const at = n => n.loc.start.line
  if (node.type === 2 && HAN.test(node.content) && !ignored(lines, at(node)))
    report('写死的中文', `${rel}:${at(node)}`, node.content.trim().replace(/\s+/g, ' ').slice(0, 100))
  const expr = e => {
    if (!e || e.type !== 4 || !/['"`]/.test(e.content)) return
    scan(`(${e.content})`, rel, at(e) - 1, ts.ScriptKind.TS, lines)
  }
  if (node.type === 5) expr(node.content)
  for (const p of node.props || []) {
    if (p.type === 6 && p.value && HAN.test(p.value.content) && !ignored(lines, at(p)))
      report('写死的中文', `${rel}:${at(p)}`, `${p.name}="${p.value.content.slice(0, 90)}"`)
    if (p.type === 7) expr(p.exp)
  }
  for (const c of node.children || []) scanTemplate(c, rel, lines)
}

for (const file of walk(SRC, /\.(vue|ts|tsx)$/)) {
  const rel = path.relative(SRC, file).split(path.sep).join('/')
  if (SKIP.some(re => re.test(rel))) continue
  const text = fs.readFileSync(file, 'utf8')
  const lines = text.split('\n')
  if (!file.endsWith('.vue')) {
    scan(text, rel, 0, file.endsWith('x') ? ts.ScriptKind.TSX : ts.ScriptKind.TS, lines)
    continue
  }
  const { descriptor } = sfc.parse(text, { filename: file })
  if (descriptor.template?.ast) scanTemplate(descriptor.template.ast, rel, lines)
  for (const s of [descriptor.script, descriptor.scriptSetup])
    if (s) scan(s.content, rel, s.loc.start.line - 1, s.lang === 'tsx' ? ts.ScriptKind.TSX : ts.ScriptKind.TS, lines)
}

const shown = filters.length
  ? problems.filter(p => filters.some(f => p.where.includes(f) || p.where.includes(f.replace(/\//g, '.'))))
  : problems
if (jsonFile) fs.writeFileSync(jsonFile, JSON.stringify(shown, null, 1))
const count = {}
shown.forEach(p => (count[p.type] = (count[p.type] || 0) + 1))
if (!jsonFile) shown.slice(0, 200).forEach(p => console.log(`✖ ${p.type}  ${p.where}  ${p.detail ?? ''}`))
if (shown.length > 200 && !jsonFile) console.log(`…… 另有 ${shown.length - 200} 条`)
console.log(
  shown.length
    ? `多语言检查：${Object.entries(count)
        .map(x => x.join(' '))
        .join('，')}`
    : '多语言检查通过'
)
process.exit(shown.length ? 1 : 0)
