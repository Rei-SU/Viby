export const description = 'Connect offers distinct actions to send and receive playback'

export async function run(app, check) {
  const result = await app.evaluate(`(async () => {
    const { connect } = await import('/lib/connect.svelte.ts')
    const { account } = await import('/lib/account.svelte.ts')
    const { player } = window.__viby
    const track = { id: 'aaaaaaaaaaa', title: 'Track A', artist: 'Artist', durationSec: 180 }
    const phone = {
      id: 'android-device-0001', name: 'Test phone', platform: 'Android',
      track, playing: false, position: 4, volume: 1, muted: false, claimAt: 0, updatedAt: Date.now()
    }
    const commands = []
    const send = connect.send
    const playHere = connect.playHere
    const publish = connect.publish
    const adoptRemote = player.adoptRemote
    const accountStatus = account.status
    const connectState = {
      available: connect.available, selfId: connect.selfId, devices: connect.devices, open: connect.open
    }
    try {
      let requestedFrom
      let adopted
      connect.send = async (input) => { commands.push(structuredClone(input)) }
      connect.playHere = async (device) => { requestedFrom = device.id }
      connect.publish = () => {}
      player.adoptRemote = async (session) => { adopted = structuredClone(session); return false }
      account.status = { state: 'signed-in', userId: 'fixture', email: 'fixture@example.invalid' }
      connect.available = true
      connect.selfId = 'desktop-device-0002'
      connect.devices = [phone]
      player.queue = [track]
      player.current = track
      player.index = 0
      player.position = 38.525
      player.playing = true
      connect.open = true
      await new Promise(requestAnimationFrame)

      const row = document.querySelector('.device-row.other')
      const sendToPhone = row?.querySelector('.handoff[aria-label="Move playback to Test phone"]')
      sendToPhone?.click()
      const sent = commands.find((command) => command.kind === 'transfer-in')
      const keptPlaying = player.playing
      row?.querySelector('.transport button[title="Play"]')?.click()
      row?.querySelector('[aria-label="Play here from Test phone"]')?.click()
      await connect.handleCommand({
        kind: 'transfer-in', from: phone.id, target: connect.selfId,
        session: { track, queue: [track], index: 0, position: 4, playing: true, shuffle: false, repeat: 'off' }
      })
      return { sent, keptPlaying, commands, requestedFrom, adopted }
    } finally {
      connect.clearPending()
      connect.send = send
      connect.playHere = playHere
      connect.publish = publish
      player.adoptRemote = adoptRemote
      Object.assign(connect, connectState)
      account.status = accountStatus
      player.playing = false
    }
  })()`)

  check('desktop sends the active queue and position to Android',
    result.sent?.target === 'android-device-0001' &&
      result.sent.session?.track?.id === 'aaaaaaaaaaa' &&
      result.sent.session?.queue[0]?.id === 'aaaaaaaaaaa' &&
      result.sent.session?.index === 0 && result.sent.session?.position === 38.525 &&
      result.sent.session?.playing === true, JSON.stringify(result.sent))
  check('desktop keeps playing while the handoff starts', result.keptPlaying === true)
  check('remote Play still sends a transport command',
    result.commands.some((command) => command.kind === 'play' && command.target === 'android-device-0001'))
  check('Play here still asks Android to send playback to desktop',
    result.requestedFrom === 'android-device-0001')
  check('desktop still passes an Android transfer to its player',
    result.adopted?.track.id === 'aaaaaaaaaaa' && result.adopted?.position === 4)
}
