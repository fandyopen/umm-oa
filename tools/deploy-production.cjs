const path = require('node:path')
const { spawnSync } = require('node:child_process')

const python = process.platform === 'win32' ? 'python' : 'python3'
const script = path.resolve(__dirname, '../back/tools/deploy_production.py')
const result = spawnSync(python, [script, ...process.argv.slice(2)], { stdio: 'inherit' })
if (result.error) throw result.error
process.exitCode = result.status ?? 1
