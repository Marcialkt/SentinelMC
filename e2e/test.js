// Starts a real Paper server with the plugin and plays on it with bots.
// Usage: node test.js <minecraft version> <plugin jar> [--no-bots]
const { spawn } = require('child_process')
const fs = require('fs')
const path = require('path')

const [version, jar] = process.argv.slice(2)
const withBots = !process.argv.includes('--no-bots')
const dir = path.join(__dirname, 'run', version)
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))

let server
let log = ''
let failed = 0

async function until (what, test, ms = 10000) {
  const end = Date.now() + ms
  while (Date.now() < end) {
    const value = await test()
    if (value) return value
    await sleep(50)
  }
  throw new Error('Timed out waiting for: ' + what)
}

function check (name, ok) {
  console.log((ok ? '  ok    ' : '  FAIL  ') + name)
  if (!ok) failed++
}

async function step (name, run) {
  console.log(name)
  try { await run() } catch (err) { check(err.message, false) }
}

// ── Server ───────────────────────────────────────────────────────────────────

async function download () {
  const api = `https://fill.papermc.io/v3/projects/paper/versions/${version}/builds/latest`
  const headers = { 'User-Agent': 'SentinelMC-CI (https://github.com/Marcialkt/SentinelMC)' }
  const build = await (await fetch(api, { headers })).json()
  const res = await fetch(build.downloads['server:default'].url, { headers })
  if (!res.ok) throw new Error('Paper download failed: ' + res.status)
  fs.writeFileSync(path.join(dir, 'paper.jar'), Buffer.from(await res.arrayBuffer()))
  console.log(`Paper ${version} build ${build.id}`)
}

async function start () {
  const from = log.length
  server = spawn('java', ['-Xmx2G', '-jar', 'paper.jar', '--nogui'], { cwd: dir })
  server.stdout.on('data', d => { log += d })
  server.stderr.on('data', d => { log += d })
  await until('server start', () => log.slice(from).includes('Done ('), 300000)
}

async function stop () {
  const gone = new Promise(resolve => server.once('exit', resolve))
  server.stdin.write('stop\n')
  await gone
}

/** Runs a console command and waits until the log shows the expected text. */
async function run (command, expected) {
  const from = log.length
  server.stdin.write(command + '\n')
  if (expected) await until(`"${expected}" after "${command}"`, () => log.slice(from).includes(expected))
}

// ── Bots ─────────────────────────────────────────────────────────────────────

async function join (username) {
  const bot = require('mineflayer').createBot({ host: '127.0.0.1', port: 25599, username, auth: 'offline' })
  bot.heard = []
  bot.on('messagestr', text => bot.heard.push(text))
  bot.on('kicked', reason => { bot.kickedWith = JSON.stringify(reason) })
  bot.on('error', err => { bot.failure = err })
  bot.on('end', () => { bot.gone = true })
  bot.once('spawn', () => { bot.ready = true })
  await until(username + ' joining', () => bot.ready || bot.kickedWith || bot.failure, 30000)
  await sleep(500)
  return bot
}

const heard = (bot, text) => until(`${bot.username} reading "${text}"`, () => bot.heard.some(t => t.includes(text)))
const text = item => JSON.stringify([item.nbt, item.components, item.displayName, item.customName, item.customLore])
const titleOf = window => window ? JSON.stringify(window.title) : ''

/** Waits until the open menu has this title and its items have arrived. */
async function menu (bot, title) {
  await until(`menu "${title}"`, () => titleOf(bot.currentWindow).includes(title))
  await sleep(300)
  return bot.currentWindow
}

const slot = (bot, item) => {
  const found = bot.currentWindow.slots.slice(0, bot.currentWindow.inventoryStart).findIndex(i => i && i.name === item)
  if (found < 0) throw new Error(`No ${item} in ${titleOf(bot.currentWindow)}`)
  return found
}
const click = async (bot, item, button = 0) => { bot.clickWindow(slot(bot, item), button, 0).catch(() => {}); await sleep(300) }
const quit = async bot => { bot.quit(); await until(bot.username + ' leaving', () => bot.gone); await sleep(500) }

// ── Tests ────────────────────────────────────────────────────────────────────

async function botTests () {
  await run('op Mod')
  let mod = await join('Mod')
  let alexander = await join('Alexander')
  await quit(await join('Alex'))
  await sleep(500)

  await step('Names must match exactly', async () => {
    await run('sentinel ban Alex 1h Griefing', 'BAN » Alex')
    await sleep(500)
    check('Alexander is still online after banning Alex', !alexander.gone)
    const alex = await join('Alex')
    check('Alex is refused with the reason', !!alex.kickedWith && alex.kickedWith.includes('Griefing'))
    await run('sentinel unban Alex', 'UNBANNED')
    const again = await join('Alex')
    check('Alex can join after the unban', again.ready && !again.kickedWith)
    await quit(again)
  })

  await step('Mute from the menu', async () => {
    mod.chat('/sentinel Alexander')
    await menu(mod, 'Intel: Alexander')
    await click(mod, 'netherite_axe')
    await menu(mod, 'Punish: Alexander')
    await click(mod, 'name_tag')
    await menu(mod, 'Mute Length: Alexander')
    await click(mod, 'clock')
    await heard(mod, 'Muting Alexander')
    mod.chat('Spamming chat')
    await heard(alexander, 'You are muted')
    check('the reason was not shown in public chat', !alexander.heard.some(t => t.includes('<Mod>')))
    mod.heard.length = 0
    alexander.chat('can you read this')
    alexander.chat('/msg Mod secret text')
    alexander.chat('/minecraft:msg Mod secret text')
    await sleep(1500)
    check('chat is blocked', !mod.heard.some(t => t.includes('can you read this')))
    check('private messages are blocked', !mod.heard.some(t => t.includes('secret text')))
    await run('sentinel unmute Alexander', 'Unmuted')
    alexander.chat('free again')
    await heard(mod, 'free again')
    check('chat works after the unmute', true)
  })

  await step('Reports', async () => {
    alexander.chat('/report Alex flying around spawn')
    await heard(mod, 'flying around spawn')
    mod.chat('/sentinel')
    await menu(mod, 'Hub')
    await click(mod, 'bell')
    await menu(mod, 'Reports')
    check('the report is listed', text(mod.currentWindow.slots[slot(mod, 'paper')]).includes('flying around spawn'))
    await click(mod, 'paper', 1)
    await heard(mod, 'Report solved')
    await sleep(500)
    check('a solved report disappears', !mod.currentWindow.slots.slice(0, 54).some(i => i && i.name === 'paper'))
  })

  await step('Audit log', async () => {
    mod.chat('/sentinel')
    await menu(mod, 'Hub')
    await click(mod, 'book')
    await menu(mod, 'Audit Log')
    const icons = mod.currentWindow.slots.slice(9, 54).filter(Boolean).map(i => i.name)
    check('shows bans and mutes: ' + icons, icons.includes('red_banner') && icons.includes('name_tag'))
    mod.closeWindow(mod.currentWindow)
  })

  await step('Protected players', async () => {
    // Ops get sentinel.exempt from the permissions.yml written in main()
    const vip = await join('Vip')
    await run('op Vip')
    await run('sentinel warn Vip testing', 'Warned')
    await heard(vip, 'You have been warned')
    check('the console can always punish', true)
    await quit(vip)
    mod.chat('/sentinel ban Vip 1h testing')
    await heard(mod, 'they are protected')
    const again = await join('Vip')
    check('staff cannot ban a protected player, even offline', again.ready && !again.kickedWith)
    await run('deop Vip')
    await quit(again)
  })

  await step('Ghost mode', async () => {
    const at = alexander.entity.position.floored().offset(1, 0, 0)
    await run(`setblock ${at.x} ${at.y} ${at.z} minecraft:chest{Items:[{Slot:0b,id:"minecraft:diamond",count:3}]}`, 'Changed the block')
    await run('tp Mod Alexander', 'Teleported')
    mod.chat('/sentinel')
    await menu(mod, 'Hub')
    await click(mod, 'ghast_spawn_egg')
    await heard(mod, 'Ghost Mode ON')
    mod.closeWindow(mod.currentWindow)
    await sleep(500)
    let lid = 0
    alexander.on('chestLidMove', (block, open) => { if (open) lid++ })
    mod.activateBlock(mod.blockAt(at)).catch(() => {})
    await menu(mod, 'Inspect')
    check('the contents are shown', mod.currentWindow.slots[0]?.name === 'diamond')
    await click(mod, 'diamond')
    await sleep(500)
    check('nobody sees the lid move', lid === 0)
    mod.closeWindow(mod.currentWindow)
    await run(`data get block ${at.x} ${at.y} ${at.z} Items`, 'diamond')
    check('the chest still has its items', true)
  })

  await step('Freeze and vanish', async () => {
    mod.chat('/sentinel Alexander')
    await menu(mod, 'Intel: Alexander')
    await click(mod, 'netherite_axe')
    await menu(mod, 'Punish: Alexander')
    await click(mod, 'packed_ice')
    await heard(alexander, 'You have been frozen')
    mod.chat('/sentinel')
    await menu(mod, 'Hub')
    await click(mod, 'ender_eye')
    await heard(mod, 'Vanish ON')
    await until('Mod leaving the player list', () => !alexander.players.Mod)
    check('vanished staff are not in the player list', true)
    mod.closeWindow(mod.currentWindow)
    await frozen(alexander)
  })

  await step('Restart', async () => {
    await run('sentinel mute Alexander perm Last second', 'Muted')
    server.stdin.write('sentinel warn Alexander right before stop\n')
    await stop()
    await start()
    alexander = await join('Alexander')
    await heard(alexander, 'still frozen')
    await frozen(alexander)
    alexander.heard.length = 0
    mod = await join('Mod')
    await heard(mod, 'still vanished')
    check('vanish survives and there is no join message',
      !alexander.players.Mod && !alexander.heard.some(t => t.includes('Mod')))
    mod.heard.length = 0
    alexander.chat('hello after restart')
    await heard(alexander, 'You are muted')
    check('mute survives', !mod.heard.some(t => t.includes('hello after restart')))
    await run('sentinel history Alexander', 'right before stop')
    check('a warn written just before /stop was saved', true)
  })

  await step('Losing the permission', async () => {
    await run('deop Mod', 'no longer')
    await until('Mod becoming visible', () => alexander.players.Mod)
    check('vanish ends when sentinel.use is lost', true)
    mod.heard.length = 0
    mod.chat('/sentinel')
    await sleep(500)
    check('the menu does not open', !titleOf(mod.currentWindow).includes('Hub'))
  })

  await quit(alexander)
  await quit(mod)
}

async function frozen (bot) {
  const before = bot.entity.position.clone()
  bot.setControlState('forward', true)
  bot.setControlState('jump', true)
  await sleep(1500)
  bot.clearControlStates()
  await sleep(700)
  check('a frozen player cannot walk away', bot.entity.position.distanceTo(before) < 0.6)
}

async function main () {
  fs.rmSync(dir, { recursive: true, force: true })
  fs.mkdirSync(path.join(dir, 'plugins'), { recursive: true })
  fs.copyFileSync(jar, path.join(dir, 'plugins', 'SentinelMC.jar'))
  fs.writeFileSync(path.join(dir, 'eula.txt'), 'eula=true\n')
  fs.writeFileSync(path.join(dir, 'server.properties'), [
    'online-mode=false', 'server-port=25599', 'level-type=minecraft\\:flat', 'spawn-protection=0',
    'spawn-monsters=false', 'enforce-secure-profile=false', 'view-distance=4', 'gamemode=survival'
  ].join('\n'))
  fs.writeFileSync(path.join(dir, 'bukkit.yml'), 'settings:\n  connection-throttle: -1\n')
  fs.writeFileSync(path.join(dir, 'permissions.yml'), 'e2e.protected:\n  default: op\n  children:\n    sentinel.exempt: true\n')
  await download()
  await start()

  await step('Console', async () => {
    await run('sentinel reload', 'Configuration reloaded')
    await run('sentinel', 'The menu only works in game')
    await run('sentinel ban Nobody soon', 'is not a length')
    await run('sentinel ban Nobody 1h', 'Player not found')
    check('console commands answer', true)
  })
  if (withBots) await botTests()
  await stop()

  const errors = log.split('\n').filter(l => /Exception|SentinelMC.*(ERROR|SEVERE)|ERROR.*Sentinel/i.test(l))
  check('no errors in the server log', errors.length === 0)
  if (errors.length || failed) console.log(log.split('\n').slice(-150).join('\n'))
  console.log(failed ? `${failed} checks failed` : 'All checks passed')
  process.exit(failed ? 1 : 0)
}

main().catch(err => {
  console.error(err)
  console.log(log.slice(-6000))
  server?.kill('SIGKILL')
  process.exit(1)
})
