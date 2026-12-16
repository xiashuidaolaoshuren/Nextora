// Starts the real backend with only the model provider faked, for the Slice 3 browser exit. Test-only: it runs the
// launcher from backend test classes against production classes, so no fake reaches the application jar or image.
// Run from the frontend folder after `npm run build`, which produces dist/.
import { spawn, spawnSync } from 'node:child_process'
import { cpSync, mkdirSync, readFileSync, rmSync } from 'node:fs'
import { delimiter, dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const frontend = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const backend = resolve(frontend, '..', 'backend')
const out = join(backend, 'target', 'e2e-fake-provider')
const windows = process.platform === 'win32'
const wrapper = join(backend, windows ? 'mvnw.cmd' : 'mvnw')

rmSync(out, { recursive: true, force: true })
mkdirSync(out, { recursive: true })

// Compile the test classes (including the launcher) and resolve the test-scope classpath for the launcher's dependencies.
const build = spawnSync(
  wrapper,
  [
    '-q',
    '-B',
    'test-compile',
    'dependency:build-classpath',
    '-Dmdep.includeScope=test',
    `-Dmdep.outputFile=${join(out, 'deps.txt')}`,
  ],
  { cwd: backend, stdio: 'inherit', shell: windows },
)
if (build.status !== 0) {
  process.exit(build.status ?? 1)
}

// Only the launcher package is copied from test classes. The rest of the test classes stay out so the application's
// component scan finds production configuration alone.
const launcherSource = join(backend, 'target', 'test-classes', 'com', 'nextora', 'e2e')
const launcherTarget = join(out, 'classes', 'com', 'nextora', 'e2e')
cpSync(launcherSource, launcherTarget, { recursive: true })
// The DeepSeek loopback bridge lives in the production package so it can create the real adapter for the browser exit.
// Only that test-support class is copied; the rest of the test classes stay out.
const bridgeSource = join(backend, 'target', 'test-classes', 'com', 'nextora', 'workspace', 'llm', 'DeepSeekLoopbackBridge.class')
const bridgeTarget = join(out, 'classes', 'com', 'nextora', 'workspace', 'llm')
mkdirSync(bridgeTarget, { recursive: true })
cpSync(bridgeSource, join(bridgeTarget, 'DeepSeekLoopbackBridge.class'))

// Serve the built frontend from the classpath location the application already uses: classpath:/static/.
const webRoot = join(out, 'web')
cpSync(join(frontend, 'dist'), join(webRoot, 'static'), { recursive: true })

const deps = readFileSync(join(out, 'deps.txt'), 'utf8').trim()
const classpath = [join(out, 'classes'), webRoot, join(backend, 'target', 'classes'), deps].join(delimiter)

const child = spawn('java', ['-cp', classpath, 'com.nextora.e2e.FakeProviderApplication'], {
  cwd: backend,
  stdio: 'inherit',
})
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => child.kill(signal))
}
child.on('exit', (code) => process.exit(code ?? 0))
