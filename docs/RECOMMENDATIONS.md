# How "For you" and Quick picks work

"For you" on Home and Quick picks in the Music tab are worked out on your phone, with no account
and no server ranking anything. All that leaves the phone are small, signed-out requests to
YouTube and YouTube Music.

## Where the suggestions come from

The app starts from what you watched in the last 90 days: videos you watched at least halfway (or
for 20 minutes), liked or saved.

For each it uses the "related videos" list YouTube shows under it: free for videos you open,
otherwise up to 12 per refresh (about 30 KB each), plus 4 for the best videos those turn up. It
also reads the feeds of your subscriptions, your most-watched channels and channels you never
watched that keep turning up beside your videos. Searches add this week's videos on your two
strongest topics and results of your two latest searches.

Quick picks do the same with songs from the last 60 days: YouTube Music's Up next queues, song
radios, new songs from the artists you play most, and the "Related" page of your strongest songs.
Until three songs count, YouTube Music's home stands in.

## How they are ordered

The app links your videos to what YouTube lists next to them and to their channels, then walks
that map from what you watched (a personalized PageRank). A video that several of your videos lead
to, near the top of their lists, scores higher.

Your history is grouped into interests (one channel, or videos YouTube lists together), and each
gets a share of the places, so one binge does not take over. On Home about one place in three is a
subscription upload and one in four a channel new to you; in Quick picks one in four is a new
artist.

## How it learns

The phone keeps a diary of what each list showed and what you did with it. A pick counts as good
when you opened it from that list within a day and watched at least half (or ten minutes), or
liked it. Picks not opened within six hours, left within 30 seconds, or rejected within a day
count against it, a rejection double. At most every six hours a Bayesian logistic
regression is fitted to the diary to adjust how much each signal matters; before 30 picks can be
judged, the hand-written rule ranks alone. Each new list ranks with weights drawn at random from
what the model believes (Thompson sampling), so it keeps exploring instead of settling early.

## What you can change

- **⋮** → **Not interested** or **Don't recommend channel** takes things out. A disliked video
  never comes back; its channel drops a little (half as much after three months), and after two
  dislikes the app stops seeking out that channel's or artist's uploads.
- On Home, a like or dislike of a Short counts half.
- Clearing your watch history also clears the diary and what was learned.
- **Settings** → **Diagnostics** shows each list's last seven days and what it learned.
