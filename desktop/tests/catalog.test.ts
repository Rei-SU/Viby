import assert from 'node:assert/strict'
import { audioTrackFor, home, search } from '../src/main/innertube/client'

const artist = 'Kenny Loggins'
const artistId = 'UCKennyLoggins'
const audioId = 'bjQ9vTsMQ4I'
const videoId = '_2hIyjSA0js'
const title = 'Footloose'

function row(id: string, credit: string, creditId: string, videoType = 'ATV') {
  const titleRun = {
    text: title,
    navigationEndpoint: {
      watchEndpoint: {
        videoId: id,
        watchEndpointMusicSupportedConfigs: { watchEndpointMusicConfig: { musicVideoType: `MUSIC_VIDEO_TYPE_${videoType}` } }
      }
    }
  }
  const artistRun = {
    text: credit,
    navigationEndpoint: {
      browseEndpoint: {
        browseId: creditId,
        browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: 'MUSIC_PAGE_TYPE_ARTIST' } }
      }
    }
  }
  return {
    musicResponsiveListItemRenderer: {
      playlistItemData: { videoId: id },
      flexColumns: [[titleRun], [artistRun]].map((runs) => ({
        musicResponsiveListItemFlexColumnRenderer: { text: { runs } }
      }))
    }
  }
}

const officialAudio = row(audioId, artist, artistId)
const wrongArtist = row('otherTrack1', 'Another Artist', 'UCAnotherArtist')
const ownUpload = row('userUpload1', artist, artistId, 'UGC')
const officialVideo = row(videoId, artist, artistId, 'OMV')
const realFetch = globalThis.fetch
let searchRows = [officialVideo, wrongArtist, ownUpload, officialAudio]

try {
  globalThis.fetch = async (url, options) => {
    if (new URL(String(url)).pathname.endsWith('/search')) {
      assert.match(JSON.parse(String(options?.body)).query, /footloose.*Kenny Loggins/i)
      return Response.json({ contents: searchRows })
    }
    assert.equal(JSON.parse(String(options?.body)).browseId, 'FEmusic_home')
    return Response.json({
      contents: [{
        musicCarouselShelfRenderer: {
          header: { musicCarouselShelfBasicHeaderRenderer: { title: { runs: [{ text: 'Song mixes' }] } } },
          contents: [officialAudio, wrongArtist]
        }
      }]
    })
  }

  assert.deepEqual((await search(`${title} ${artist}`, 'songs')).map((item) => item.videoType), [
    'audio', 'audio', 'video', 'ugc'
  ])
  const match = await audioTrackFor(videoId, `${title} (Official Video)`, artist)
  assert.ok(match)
  assert.equal(match.id, audioId)
  assert.equal(match.videoType, 'audio')
  assert.deepEqual(match.artists, [artist])
  searchRows = [wrongArtist, ownUpload]
  assert.equal(await audioTrackFor('otherVideo1', title, artist), null)
  console.log('  PASS  official audio matches the credited video and refuses covers and uploads')

  const shelves = await home()
  assert.equal(shelves.length, 1)
  assert.equal(shelves[0].title, 'Song mixes')
  assert.equal(shelves[0].items.length, 2)
  assert.deepEqual(shelves[0].items.map((item) => [item.kind, item.id, item.parts?.[0]?.entity, item.parts?.[0]?.artistId]), [
    ['song', audioId, 'artist', artistId],
    ['song', 'otherTrack1', 'artist', 'UCAnotherArtist']
  ])
  console.log('  PASS  Home preserves each song’s linked artist ID')
} finally {
  globalThis.fetch = realFetch
}
