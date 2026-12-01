import fs from 'node:fs/promises'
import path from 'node:path'
import { DefaultArtifactClient } from '@actions/artifact'

async function collect(location, files) {
  const stat = await fs.lstat(location).catch(error => {
    if (error.code !== 'ENOENT') throw error
  })
  if (!stat || stat.isSymbolicLink()) return
  if (stat.isFile()) {
    files.push(location)
  } else if (stat.isDirectory()) {
    for (const name of await fs.readdir(location)) {
      await collect(path.join(location, name), files)
    }
  }
}

async function upload() {
  const root = await fs.realpath(process.env.GITHUB_WORKSPACE)
  const files = []
  for (const item of ['.tools/e2e-results', '.tools/emulator.log',
    'app/build/reports/tests', 'app/build/reports/lint-results-debug.html']) {
    const location = path.join(root, item)
    const resolved = await fs.realpath(location).catch(error => {
      if (error.code !== 'ENOENT') throw error
    })
    if (resolved === location) await collect(location, files)
  }
  if (files.length) {
    await new DefaultArtifactClient().uploadArtifact('perilog-test-results', files, root, { retentionDays: 14 })
  } else {
    console.warn('No diagnostic reports were produced.')
  }
}

upload().catch(error => {
  console.error(error.message)
  process.exitCode = 1
})
