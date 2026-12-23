// Channel feeds for Home: parsing YouTube's RSS, refreshing at most every 6 hours, newest first.

import test from 'node:test';
import assert from 'node:assert/strict';

import { feedUrl, homeFeed, parseFeed, refreshFeeds } from '../src/lib/feeds.js';
import { MemoryStore } from '../src/lib/store.js';

const CH = 'UCabcdefghijklmnopqrstuv';
const FEED = `<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
 <link rel="self" href="http://www.youtube.com/feeds/videos.xml?channel_id=${CH}"/>
 <id>yt:channel:abcdefghijklmnopqrstuv</id>
 <yt:channelId>abcdefghijklmnopqrstuv</yt:channelId>
 <title>Tom &amp; Jerry&#39;s</title>
 <author>
  <name>Tom &amp; Jerry&#39;s</name>
  <uri>https://www.youtube.com/channel/${CH}</uri>
 </author>
 <entry>
  <id>yt:video:AAAAAAAAAAA</id>
  <yt:videoId>AAAAAAAAAAA</yt:videoId>
  <yt:channelId>${CH}</yt:channelId>
  <title>First &lt;video&gt; &amp; more</title>
  <link rel="alternate" href="https://www.youtube.com/watch?v=AAAAAAAAAAA"/>
  <author><name>Tom &amp; Jerry&#39;s</name></author>
  <published>2026-12-20T10:00:00+00:00</published>
  <media:group><media:community><media:statistics views="1234"/></media:community></media:group>
 </entry>
 <entry>
  <id>yt:video:BBBBBBBBBBB</id>
  <yt:videoId>BBBBBBBBBBB</yt:videoId>
  <yt:channelId>${CH}</yt:channelId>
  <title>A short</title>
  <link rel="alternate" href="https://www.youtube.com/shorts/BBBBBBBBBBB"/>
  <author><name>Tom &amp; Jerry&#39;s</name></author>
  <published>2026-12-22T10:00:00+00:00</published>
 </entry>
 <entry>
  <id>yt:video:CCCCCCCCCCC</id>
  <yt:videoId>CCCCCCCCCCC</yt:videoId>
  <title>Newest</title>
  <link rel="alternate" href="https://www.youtube.com/watch?v=CCCCCCCCCCC"/>
  <published>2026-12-23T08:00:00+00:00</published>
 </entry>
</feed>`;

test('parses entries, entities, views and Shorts', () => {
    const items = parseFeed(FEED, CH);
    assert.equal(items.length, 3);
    assert.deepEqual(items[0], {
        videoId: 'AAAAAAAAAAA', title: 'First <video> & more', channelId: CH, channelName: 'Tom & Jerry\'s',
        published: Date.parse('2026-12-20T10:00:00Z'), views: 1234, short: false
    });
    assert.equal(items[1].short, true);
    assert.equal(items[2].channelId, CH, 'the feed\'s channel when the entry has none');
    assert.equal(items[2].channelName, 'Tom & Jerry\'s');
    assert.deepEqual(parseFeed('<html>not a feed</html>'), []);
});

test('refreshes due feeds only, without cookies; Home is newest first without Shorts', async () => {
    const store = new MemoryStore();
    let t = 1_000_000_000_000;
    const calls = [];
    const fetch = async (url, init) => {
        calls.push({ url, credentials: init.credentials });
        if (url.includes('UCbroken')) return new Response('', { status: 500 });
        return new Response(FEED, { status: 200 });
    };
    const now = () => t;
    assert.equal(await refreshFeeds(store, [CH, 'UCbroken'], { now, fetch }), 1);
    assert.deepEqual(calls.map((c) => c.url), [feedUrl(CH), feedUrl('UCbroken')]);
    assert.ok(calls.every((c) => c.credentials === 'omit'));
    assert.equal((await store.getFeed('UCbroken')).failed, true);
    calls.length = 0;
    t += 3600 * 1000;
    assert.equal(await refreshFeeds(store, [CH], { now, fetch }), 0, 'fresh: not fetched again');
    assert.equal(await refreshFeeds(store, [CH], { now, fetch, force: true }), 1, 'pull to refresh');
    t += 60 * 1000;
    assert.equal(await refreshFeeds(store, [CH], { now, fetch, force: true }), 0, 'not twice in 10 minutes');
    const home = await homeFeed(store, [{ k: CH, name: 'Tom' }]);
    assert.deepEqual(home.map((i) => i.videoId), ['CCCCCCCCCCC', 'AAAAAAAAAAA']);
    assert.deepEqual(await homeFeed(store, []), [], 'only subscribed channels');
});
