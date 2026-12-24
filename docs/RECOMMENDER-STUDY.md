<!-- Drafted 2026-12-24 by a research workflow (code-level spec of the current recommender, three verified surveys of other open-source clients, an evaluation-method note), then reviewed and corrected by a critic who checked it against the code at 5cfc2a9 and simulated the interleaving rule. Nothing here is implemented yet; every change needs the owner's agreement. -->

# StreamShield recommendations: survey and study plan (revised draft, 2026-12-24)

> **Status (2026-12-24): the study is not being pursued.** The owner decided against a new
> statistical modelling exercise (no diary, baseline, off-policy evaluation or interleaving
> test). Only these fixes from sections 4.2 and 4.3 were approved and built: L1 (openings tied
> to their list, page and place), L3 (a)-(g) (label corrections), L4 (learner housekeeping), E1,
> E4 and E5 (cost cuts), and KDoc corrections for W15 and W16 (labels version 7 / 6; AGENTS.md
> "Learned ranking" and "Play interruptions"). Section 2 and the weak points describe the
> recommender *before* those fixes. The rest is kept as background for any later decision; the
> "Later" items (diary, export) wait for the owner.

**Sources cited.**
- [A] is the code-level spec of the current recommender at HEAD 5cfc2a9. This review re-checked several of its points in the code: RecRanker.kt:220-233, RecLearner.kt:76-92, RecLog.kt:39 and 122-139, RecGraph.kt:214-259, ForYouRule.kt:578-580, ForYouRepository.kt:191-273 and 396-406, HomeScreen.kt:346-357, and MusicScreen.kt:503-519.
- [B-flow], [B-music] and [B-others] are the three surveys of other open-source clients, all at December 2026 commits.
- [C] is the evaluation method note for one user's data. Its labels P#, LR# and E# are kept only as pointers; the text here stands on its own.
- "est." marks an estimate that was not measured on a phone.
- Appendix A explains the app and statistics terms.

---

## 1. Summary in plain language

**What we will do.**
- The app keeps a better diary of what "For you" and "Quick picks" showed: in what order, why, which random draw, and how long each card was really on screen.
- The recommender code stays frozen while 8 weeks of baseline are collected.
- You export the diary to the PC about once a month; the first export comes after about 10 days.
- On the PC we test each idea against your past lists. Only the one or two best ideas get a live, blind test on the phone.
- You decide what to keep, and the rule gets a new version number.

**Why we need the diary first.** Today's logs cannot answer "would rule B have shown you better picks than rule A?", for five reasons:
- An opening does not record which list or place it came from, so one opening can mark several lists as "good".
- Any visible pixel counts as "shown", including cards under the top bar and the column that only peeks in.
- The random draws behind each list are not saved, so a list cannot be rebuilt. The model is overwritten at each refit.
- Some labels are wrong for reasons that have nothing to do with taste:
  - an opening whose video never started counts as a rejection;
  - a video continued on another device counts as abandoned;
  - a like from months before counts as a success.
- The data the labels need (plays, feedback, likes) sit in the app's database, which is not exported today.

Fixing this costs little.

**The resource promise.** The phone's only new job is writing a few more lines:
- about 5-20 ms of CPU per list (est.), on the thread that already saves the list;
- under 0.5 MB of extra memory while writing;
- about 0.25-0.35 MB a day (up to ~0.7 MB a day in the first week), in an on-phone store capped at 16 MB;
- no network, no background job and no new wake-ups;
- all of it behind a Diagnostics switch that is off by default.

The always-on part adds about 30-45 bytes to each line already logged.

All heavy statistics run on the PC: Monte Carlo propensities, bootstraps, model fits and title tests. Any idea that adds requests, megabytes of RAM or background work is rejected, or allowed only if it replaces something of equal cost. Several items lower today's cost:
- the log-pruning fix (E1);
- a lighter model refit (E5, about 10 MB less peak memory, est.);
- an early stop for the fit (L4);
- smaller or streamed network answers (E2/E2b);
- fewer refetches (E3a).

**What the other apps teach.** None of the roughly 30 clients surveyed fits a model to outcomes. A keyword search found no Thompson sampling, PageRank or logistic regression [B-music C1]. Flow is the only comparable engine. It is hand-tuned with about 20 fixed weights and has a public record of failures (issue #907: "about 1 in 10 relevant" at ~300 interactions) [B-flow]. Worth borrowing:
- cheap new information: your own listening order, time of day, how long a card was really on screen, whether an early exit was an interruption, and the same song uploaded twice;
- guardrails: near-duplicate titles and runs of picks from one seed.

Each is tested before adoption.

**Honest limits.** One person gives about 4-5 good picks a day on Home. That is a planning assumption, measured first. So only large effects can be detected:
- **Offline**, one month of data estimates a list's value to about ±40%. The offline check therefore only screens out clear losers. It cannot prove gains.
- **Live**, the blind test compares lists on which you opened something good. This simulation assumes ~2 such lists a day, and the real number is measured first:
  - a 65:35 preference is found about 9 times in 10 within 10 weeks, usually by week 5;
  - a 60:40 preference only about half the time;
  - at 1 such list a day, these fall to about 6 and 3 in 10.

So the plan screens many ideas cheaply on the PC and confirms only a few live.

**Decisions for you** (the rules are owner-reviewed):
1. Agree to the logging, the opt-in switch, the 16 MB store and the export every 4 weeks.
2. Whether the corrected opening attribution (L1) also goes live in the phone's learner before the baseline. This is recommended, because the baseline then runs under one label rule, but it changes the reviewed label rule.
3. Whether the titles of candidates may be kept in the on-phone store. R6-R9 cannot be fully tested without them.
4. A freeze of the recommender code and list screens for the 8 baseline weeks.
5. Sign the dated pre-registration before the first holdout day.
6. Agree to each live test.
7. Settle the "spec or code?" questions: R2, and L3 (a)-(g).
8. Optional: X1 (random swaps), U1-U3.
9. The final keep-or-drop call for each candidate.

---

## 2. How StreamShield's recommender works today, and its weak points

### 2.1 Home "For you" (ForYouRule v6) [A]

- **When it runs.** Only while the app is in front: at start, on coming to the front, on tab select, on pull-down and when a sync arrives. A refresh is due when the list is older than 4 h, or older than 45 min with something watched at least halfway since. No WorkManager job touches For you.
- **Seeds.** Non-music videos from the last 90 days that were watched ≥50% or ≥20 min, or liked, or saved.
  - Strength = (engagement + 1·liked + 0.5·saved) × (0.5·0.5^(d/2) + 0.5·0.5^(d/45)), ×1.5 if watched in the last 3 h.
  - The pool is the top 40. With no seeds, the 5 newest subscription uploads are used instead.
  - Plays on other devices (sync) count toward "watched".
- **Candidates.**
  - A: subscription uploads (from the app's database, no request).
  - B: related lists of up to 12 seeds, drawn with probability ∝ strength. Each is one MWEB `next` request, about 29-37 KB on the wire and 0.22-0.28 MB of JSON.
  - C: related lists of the 4 best B videos.
  - D: RSS of up to 5 followed channels.
  - N: RSS of up to 8 neighbour channels.
  - E: 1 search.
  - F: up to 2 "this week" searches.
  - Worst case: 32 requests and about 0.8-1.3 MB per refresh. AGENTS.md's budget sentence leaves out F and N.
- **Relevance.** Personalised PageRank on an undirected graph, restart 0.25, 20 iterations.
  - Edges: seed to listed video 1/sqrt(1+place); video to channel 0.5 per occurrence.
  - R = 2.5·ppr / max.
- **Score.** A + D + N + E + F + R + pop + chan, then ×0.6^k.
  - k counts earlier lists that showed the video unopened. It keeps growing as long as no more than 3 days pass between showings, and resets after 3 days unseen or when the video is opened (code).
  - Candidates whose rule score is ≤ 0 are dropped, also in learned mode (code).
  - Quick exits (opened, under 30 s and under 25%) are excluded and lower their channel by 0.15 each.
  - Dislikes and Not interested take 0.25·0.5^(d/90) each, at most 0.5 in total. Two or more dislikes drop the channel from D and N.
- **Interests and order.**
  - Seeds are merged by union-find (same channel, one lists the other, or ≥2 shared listed videos), up to 6 interests. Each interest's share is ∝ strength^0.7.
  - Up to 4 fresh subscription uploads are pinned at the top (not after 2 lists showed them unopened).
  - Places then follow the pattern OOSNOSNOSNOS. Each kind's queue is sorted once by score/0.35 + Gumbel, which is a Plackett-Luce draw.
  - O places go to the interest furthest below its share; ties are broken by the order of the candidate list (code).
  - At most 2 per channel in any 20 places. Lists hold 200 items; "load more" appends up to 100 and restarts the pattern.
- **Learned ranker.**
  - Bayesian logistic regression with 13 parameters and a prior centred on the rule: N(1, 0.5²) on the parts, N(−0.5, 0.5²) on imp, N(−3.5, 1.5²) on the intercept.
  - Fit: Newton MAP plus Laplace covariance, every 6 h, on the last 15,000 shown rows from 90 days.
  - Used once there are ≥30 judged rows. Each list draws θ from the posterior (Thompson sampling), and θ·x replaces the rule score inside the same order().
- **Labels** (recomputed at each fit, never stored), checked in this order:
  1. REJECTED (weight 2): a Not interested or dislike at any time after the pick was shown.
  2. GOOD: opened within 24 h and played ≥ min(10 min, half the length), or liked. "Liked" is read at fit time, so a like given at any time counts.
  3. LEFT_AT_ONCE (weight 1.5): played under 30 s. This includes openings with no play at all.
  4. OPENED_NOT_GOOD (weight 1).
  5. IGNORED (weight 1): not opened 6 h after being shown.
  - Only this device's plays count. Plays synced from other devices do not.

### 2.2 Music "Quick picks" (MusicForYouRule v5) [A]

- **Seeds.** Last 60 days. Strength = f·clock·(1+ln plays) + liked + 0.5·saved. Top 30.
- **Candidates.**
  - Up next queues captured from the page (free).
  - Radios (RDAMVM) of up to 8 seeds.
  - Related pages (MPTRt_) of up to 3 seeds.
  - RSS of 5 artists and of 6 similar artists.
- **Relevance and exclusions.** R uses reach = ppr minus the restart mass. Songs played ≥50% in the last 14 days are excluded.
- **Order and model.** Pattern OOON, no pins. Shown as columns of 4 rows; the next column peeks in by about 16 dp. The learned model has 10 parameters. A new listener with fewer than 3 seeds starts from YouTube Music's home songs.

### 2.3 Cost today [A]

- **CPU.**
  - On the PC's desktop JVM, rank() takes 13.5-14.5 ms and order() 0.9 ms.
  - A fit takes 2.8 ms (3,000 rows) to 7.7 ms (15,000 rows).
  - A refresh is about 30-90 ms of desktop CPU, est. 0.1-0.9 s on a phone, not counting JSON parsing.
  - Parsing is a large share: 0.22-0.62 MB of JSON per request with org.json.
- **Memory, during a refresh.**
  - The graph takes 2-5 MB.
  - Each parsed response is 1-3 MB, with 3 parsed at once.
  - A refit takes up to 15-20 MB, mostly because every log line is parsed into a HashMap (code).
- **Storage.** rec_*.jsonl up to about 3 MB each; title logs about 2.6 MB each; for_you.json 0.4-0.8 MB; music_for_you.json up to 1-1.5 MB.

### 2.4 Weak points (numbered for reference in section 4)

**Measurement**
- **W1.** An opening carries no list, page or place. It is matched by video id within [shown − 60 s, shown + 24 h], so one opening can make several lists' rows GOOD. Music records taps on the New releases and Forgotten favorites shelves as Quick picks openings (code: playSong → musicForYou.opened).
- **W2.** The logged place is the index in the current, already edited list, so a "Not interested" shifts every later place by one.
- **W3.** Any visible pixel counts as shown. This includes cards under Home's hiding top bar or the floating player card, and the Quick picks column that only peeks in. It inflates k and the IGNORED negatives.
- **W4.** The policy cannot be rebuilt from the logs. Not logged:
  - the θ draw;
  - rule or learned mode;
  - the score actually used;
  - the random seed;
  - the candidate set;
  - each item's slot kind and interest.

  "Load more" reuses g but draws θ again and reseeds. The model file is overwritten at each refit.
- **W5.** One `Random(now)` feeds the seed-fetch draw, the θ draw and the Gumbel keys. All queues share one stream, so the presence of one candidate changes every other candidate's key.

**Labels**
- **W6.** A rejection at any later time overrides GOOD (RecRanker.kt:220, checked first, no upper bound).
- **W7.** "Don't recommend channel" is documented with weight 2 but is not read (RecLearner.kt:84-87). It targets a channel, and shown lines carry no channel, so it cannot be applied today.
- **W8.** LEFT_AT_ONCE uses only the under-30-s test, not the 25% test that quick exits use. Exits caused by a call, the screen turning off or the app being left are treated as rejections of the video.
- **W9.** "Liked" counts only for picks opened from the list. It is read at fit time, so a like given before the pick was shown counts, and an unlike erases the label.
- **W21.** An opening whose video never started (network error, bot check, player error) has 0 s played and becomes LEFT_AT_ONCE with weight 1.5 (RecRanker.kt:226-232).
- **W22.** Labels ignore plays on your other devices, though seeds count them (listenedTotals includes sync_heard). The approved "Continue on another device" will make every hand-off look like a quick exit.

**Learner**
- **W10.** It switches on at 30 judged rows, which is about 1 positive at a 3% rate. Draws then come from roughly the prior: rel lies in about [0, 2] with 95% probability.
- **W11.** The 0.35 Gumbel temperature makes the top places nearly deterministic (a score gap of 2 gives odds of about 300:1). Alternatives get tiny propensities, which limits offline evaluation.
- **W12.** The prior only approximates the rule: −0.5·k is additive in log-odds, while the rule multiplies the score by 0.6^k.
- **W13.** fit() always runs 12 Newton iterations. If a solve, inversion or Cholesky step fails, it silently returns the prior and drops all the data (RecRanker.kt:123-132).
- **W14.** 13 parameters against roughly 100-300 positives. With the informative prior this is less critical than the classical "10 events per variable" suggests, but each added feature still needs evidence.

**Spec versus code**
- **W15.** The video–channel edge adds up to 0.5·m, not the flat 0.5 the KDoc states. Places in a list are counted after exclusions.
- **W16.** The RELATED parts of the score are always 0, so related videos score only through R, pop and chan. This may be intended; it should be stated in the KDoc.

**Cost**
- **W17.** RecLog prune thrash. Pruning starts when the file exceeds 3 MB and keeps 90 days and ≤20,000 lines. If 90 days of lines exceed 3 MB, which happens at about 175 seen picks a day at today's ~191 B per line, the file is still over the limit after every prune. Every flush (each opening, each app hide) then re-reads, JSON-parses and rewrites the whole file. With the planned ~225 B lines this starts at ~150 a day, the planning volume.
- **W18.** Full-table reads of the app's database on every refresh and "load more"; play_events is never pruned.
- **W19.** for_you.json and music_for_you.json (0.4-1.5 MB) are rewritten on every save and every app hide. The rec files sit in Auto Backup, and so does the whole database, including the watch history and play log. The issue is the 25 MB Auto Backup quota (above it, Android stops backing up the app) more than privacy.
- **W20.** Every response is decompressed and parsed in full: 0.22-0.62 MB of JSON per request, with org.json.

---

## 3. What the other apps do

**Apps surveyed.**
- With their own recommender:
  - Flow (video and music) and TubeHaus;
  - the Metrolist/InnerTune line;
  - Prism and Echo;
  - the ViMusic line (ViMusic, ViTune, RiMusic, Kreate);
  - Musify, Namida, lumtub and ytify;
  - iv-suggest (server-side).
- Not personalised: Invidious Popular and Tournesol.
- With no recommender of their own (YouTube's home or plain feeds): LibreTube, FreeTube, NewPipe, Piped, Grayjay, SmartTube/NewTube/Litube, SimpMusic, Harmony, Gyawun, OuterTune lite, NouTube/YTPro and Unhook [B-others].

| Component | StreamShield today [A] | Flow [B-flow] | TubeHaus [B-others] | Music-only clients [B-music] | New information for us? |
|---|---|---|---|---|---|
| Candidates | Related lists (12 + 4 deep), subscriptions, followed and neighbour RSS, 1 search + 2 this-week searches. Music: radios, Related pages, page queues. ≤32 requests | Subscriptions (RSS + 10-18 channel Videos tabs on every refresh), 4+5 related seeds, up to 12 searches built from title words, channel memory, neighbours. ~26-55 requests | Related lists saved at watch time (free), 14-day subscriptions, 5-9 keyword searches, liked and neighbour channels | One radio per played song kept forever (Metrolist, InnerTune); one seed's Related page (ViMusic line); 3 radios (Prism); own history only (Namida) | **Own listening order** (Namida, Prism). Long-lived lists are a cost idea, not new information. StreamShield already gets free lists from the player page |
| Scoring | PageRank relevance + source terms + popularity + channel affinity, ×0.6^k; learned weights | ~20 hand-set factors on TF-IDF topic cosine, time-of-day vectors, Beta exploration bonus, channel click-rate EMA, clickbait floor; optional 128-d title vectors | Additive channel + keyword scores, time-of-week bucket, source bonus, N(0, 0.2²) noise | Count of seed radios listing a song (Metrolist); ACT-R activation and novelty target (Flow music); hand-set logistic (Prism); co-occurrence (Namida) | **Title text** (words, embeddings), **time of day/week**, **same-song identity**, **channel-level fatigue**. The rest re-weights signals we already use |
| Feedback learning | Bayesian logistic regression with Thompson sampling; quick exits and dislikes as rule penalties | Per-event additive updates; lane open-rates adapt slot shares (its only adaptive part); interrupted views are not skips, autoplay is not a click (#2768) | Additive per viewing, 2% a day decay | Artist EMAs, discovery appetite (Flow music), skip-based doubt (Prism); none in most | **Interruption context** on exits; **open-rates per place kind** |
| Guardrails | ≤2 per channel per 20, interest quotas, 1 in 4 new, exclusions, 0.6^k | Seen only if ≥50% visible for ≥1 s; title similarity ≤0.55; ≤3 of 8 per search or seed; ≤2 of one subject in a row; session fatigue | ≤3 per channel, title Jaccard ≥0.6 dropped, ≤3 per topic in the first 20, every 5th place explores | Same-song key (Prism, Echo); ≤3 per artist; "served recently" rest (Prism) | **Dwell-based exposure**, **duplicate songs across uploads**, **runs from one seed** |
| Cold start | Subscription uploads (Home); YouTube Music home songs (Music) | Onboarding topics, starter searches, heavy jitter under 30 interactions | 20 starter topics; Takeout import | YouTube's own Quick picks until enough plays (Metrolist; Prism at 15); hard-coded seed videos (ViMusic line) | Nothing new; StreamShield's fallbacks already exist |
| Explainability | Diagnostics aggregates; a logcat line per refresh | "Why you see this" on each card; Your taste screen; export, reset, Undo | Learned screen; profiles; "Don't learn" | Prism: recommendation history | Per-card "why" lines help sanity checks (U2). "Don't learn" and Flow's "Mark as repetitive" give **cleaner labels** (U1, U3) |
| Evaluation practice | RecLog and Diagnostics stats | One author's replay of 6 Home loads (67.0% → 82.9% "wanted"); simulated-user floors in tests | None | None | **Nobody does off-policy evaluation or interleaving**; this plan would be new |

**Failure lessons worth keeping:**
- **Flow #907.** Single title words, channel names and generic phrases became interests and searches; most bad cards came from the search lane.
- **Flow #2735.** An IDF computed over the viewer's own titles boosted decorative rare words.
- **Flow #2102.** Eight videos on one news story in a row, because spacing was by channel only.
- **Flow #2204.** Out of memory on a 128 MB TV while parsing many large responses at once (relevant to W20 and E2/E2b).
- **InnerTune, Echo and OuterTune.** A SQL bare-column bug miscounts referrers.
- **Prism #297.** Quick picks refreshed several times on launch. StreamShield guards its refresh with a lock and a due-check (ForYouRepository.refresh); keep it so.
- **Echo.** It sends liked songs to an LLM. That contradicts StreamShield's agreed AI plan.

**Not carried forward, and why.**
- Flow's clickbait floor: hand-set title heuristics, never tested.
- Flow's Beta exploration bonus and TubeHaus's noise: Thompson sampling already explores.
- Channel click-rate EMA: covered by R5(b).
- Takeout import and onboarding topics: cold start is not this study's question.
- Session fatigue *within* a sitting: k counts across lists, not within one. It is worth a later feature once the `v` lines show how sittings look.

---

## 4. Candidate improvements

**How each class can be judged.** The class decides the method:
- **L, labels and logging fixes.** Nothing shown changes, unless the learner's labels change (then you agree first). Judged by how many labels change and how the fit moves.
- **E, engineering cost cuts.** Behaviour is the same, or nearly the same with a stated check. Measured on the emulator: thread CPU time, bytes, peak memory, and that outputs are equal.
- **R, re-ranking the same candidates.** Judged offline by off-policy evaluation (OPE) on the PC [C, E2-E7], then by team-draft interleaving on the phone.
  - The primary estimator is PBM-SNIPS by default. IP-SNIPS and doubly robust (DR) are checks. Step 7 may switch the primary, and the switch is recorded before the holdout.
  - New features first get a shadow test (log-loss on later weeks).
  - A candidate that uses the learner is evaluated prequentially: at each page it uses the model it would have had then, refitted every 6 h only on rows labelled before that page.
- **G, candidate generation.** OPE cannot judge new candidates, because their logging propensity is 0. They are judged by:
  - offline recall;
  - a randomised test whose unit is the fetch (each seed or topic gets a logged coin, and candidates carry the coin of the list they came from), or week-long blocks, because fetched lists stay in the cache for 1-7 days and would feed both arms;
  - metrics split by source.

  The request count stays equal.
- **C, list composition** (pattern, shares, pins). Neither OPE nor interleaving can judge these. They need a switchback lasting months and only make sense for large effects.

**Rules for every candidate.**
- Its parameters are fixed before its OPE value is computed: taken from the sources, or from descriptive analyses that do not use outcomes.
- Each parameter variant counts as a separate candidate.

**Primary metric for every R item: V_K.** This is the expected number of good picks among the first K non-pinned places of a refresh page.
- "Load more" pages start after place 200 and are rarely reached, so they are excluded.
- Position effects are modelled by absolute place, with pins counted.
- **The K rule** (fixed now; applied to study weeks 1-2): the median deepest place seen for ≥1 s on refresh pages, rounded up to a whole pattern cycle (Home: 12 or 24) or a whole column (Music: 4 or 8). Provisionally K = 12 for Home and 8 for Music.

**Guardrails.**
- Rejections per 100 examined places, and the share of openings left at once. Both are too rare to estimate per policy offline, so they are checked in live tests.
- CPU ms, requests, bytes and peak memory per refresh, measured on the emulator, with a tolerance of +10%.

### 4.1 Overview

| ID | Change | Class | Phone cost (est.) | Verdict |
|---|---|---|---|---|
| L1 | Openings carry list, page, place and surface; shown lines carry a channel hash | logging fix | +25 B per opening, +18 B per shown line | **Do first** |
| L2 | "Seen" means ≥50% of the card uncovered for ≥1 s | exposure and labels | tiny per-frame arithmetic while scrolling | **Test** (log now, switch later) |
| L3 | Label corrections (a-g) | labels | a few flags per play | **Test**; your call |
| L4 | Newton early stop; keep the last model if a fit fails | learner housekeeping | lowers CPU slightly | **Do** |
| E1 | RecLog pruning by bytes, with a cheap parse | cost | removes repeated full rewrites | **Do**, before new fields |
| E2 | FieldMask on InnerTune requests | cost | lowers network, parse CPU and heap | **Test** on the emulator |
| E2b | Streaming parse of responses | cost | lowers parse heap and CPU | **Test** if E2 fails or proves risky |
| E3a | Refetch stable lists less often (same seeds) | cost | fewer requests | **Test** stability first |
| E3b | Same requests, more seeds covered | G | 0 | **Maybe** |
| E4 | Save only when changed; read 90 days of plays through an index | cost | lowers | **Do** (the index needs a database migration) |
| E5 | Refit reads log rows into compact arrays | cost | about −10 MB peak heap at a refit | **Do** |
| R1 | Exploration dose (posterior mean, temperature) | R | 0 | **Test** |
| R2 | Graph as the spec says (flat edge, raw place) | R | 0 | **Test** (low priority) |
| R3 | Own co-listening edges (Music) | R | ~10 ms per refresh, <1 MB transient | **Test** (the interest-joining option is class C) |
| R4 | Time-of-week feature | R (feature) | <1 ms + one query (5-20 ms) | **Test**, Music first |
| R5 | (a) channel fatigue feature; (b) channel random effect | R (feature) | <100 KB | (a) **Test**; (b) **Maybe** |
| R6 | Same-song key (Music) | R (guardrail) | <5 ms, ~200 KB transient | **Test** |
| R7 | Near-duplicate titles and run spacing | R (guardrail) | <5 ms | **Test** |
| R8 | Word-match signal with specificity (AI step 1) | R (feature) | 47 KB asset per language (also downloaded with each update), ≤0.5 MB during a refresh | **Test**, shadow on the PC |
| R9 | Static title-vector table (AI step 2) | R (feature) | +2.4 MB APK, downloaded with **every** update; 4-8 MB heap during a refresh | **Maybe**, PC shadow only |
| R10 | ACT-R recency for music seeds | seeds | ~26 KB | **Maybe**, PC check |
| G1 | Rotate the this-week search topics | G | 0 extra requests | **Maybe** (slow to judge) |
| G2 | Similar artists' top songs instead of RSS | G | must not add requests | **Maybe** (measure first) |
| C1 | Open-rates per place kind; adaptive pattern | C | 0 | Stage 1 **Test**; stage 2 **Maybe** |
| C2 | Music discovery appetite | C | 0 | **Later** |
| X1 | Logged random swaps among the first places | design option | 0 | **Maybe** (if step 6 finds too few natural swaps) |
| T1 | Simulated-user test bench | PC tooling | 0 | **Test** (as tooling) |
| U1 | "Less of this for now" | UX | 0 | Your taste choice |
| U2 | "Why you see this" line on cards | UX | a few bytes per card | Your taste choice |
| U3 | "Don't learn from this session" | UX / labels | 0 | Your taste choice |

### 4.2 Labels and logging fixes

**L1. Openings with context** [C LR1, LR8; W1, W7]
- *Definition.*
  - Opened lines get `g`, `pg` (page: 0 for a refresh, then 1, 2, ... for each "load more"), `p0` (original place) and `sf` (surface).
  - Shown lines get `pg`, `p0` and `ch`, a 64-bit hash of the channel or artist key.
  - The label code matches an opening only to the shown line with the same (g, pg, id).
  - Quick picks labels count only `sf=q` taps; the other Music shelves keep their own surface.
- *Hypothesis.* A measurable share of today's GOOD labels comes from duplicate matches and from other shelves.
- *Metric.* The share of shown rows whose label changes, and the shift in the logpos and imp coefficients.
- *Test.* Old and new label code on the same exported weeks.
- *Your decision.* Whether the phone's learner switches to the new matching at the logging build, before the baseline. This is recommended, so that the baseline and holdout run under one label rule. Otherwise it is computed on the PC only until the first decision point.
- *Cost.* +25 B per opening (a few a day) and +18 B per shown line.
- *Verdict.* **Do first.** Everything else depends on it.

**L2. Dwell-gated exposure** [B-flow, Flow ImpressionDwell; B-others I8; C LR7; W3]
- *Definition.*
  - For each card the app records two things, written to a separate `e` line when the card leaves the screen or the visit ends:
    - its largest *uncovered* visible fraction, measured against the part of the screen not covered by the top bar, the bottom tabs or the floating player card;
    - its total dwell.
  - Fractions are quantised to tenths, so the work per scroll frame stays tiny.
  - After phase 2, if adopted, "seen" changes everywhere (the k count, IGNORED labels, shown rows) to ≥50% uncovered for ≥1 s. The peeking Quick picks column stops counting.
- *Hypothesis.* Rows with dwell under 1 s have an opening rate below a third of the rate for rows of 1 s or more. A learner fitted on dwell-gated rows has lower log-loss on later weeks. The comparison is made on a fixed set of rows with dwell ≥1 s.
- *Metric.* The paired, day-bootstrap difference in that later-week log-loss.
- *Test.* On the PC after 4 weeks of `e` lines.
- *Cost.* A map of entry times in the existing visibility collector. Check frame times on the emulator.
- *Verdict.* **Test.** It also makes Flow's hard seen-gate unnecessary: with honest impressions, the learner's imp weight decides how hard repeats are pushed down.

**L3. Label corrections** [W6-W9, W21, W22; B-flow I5; B-others I9; Flow PR #2768]
- *Definitions.*
  - (a) A rejection counts against a shown pick only within 24 h after it was shown.
  - (b) "Don't recommend channel" weighs 2 against that channel's picks shown in the 24 h before it, as the KDoc says (needs `ch`), or the KDoc is changed.
  - (c) LEFT_AT_ONCE requires under 30 s *and* under 25% of the length, like a quick exit.
  - (d) Interruption-aware labels. An opening left within 30 s gets no label, and is not a quick exit, if in that time audio focus was lost (a call, another app's sound) or the screen went off. Two cases follow:
    - if the video is resumed within 24 h, the label is computed from the total time played;
    - "app hidden" alone is analysed separately, because leaving the app can itself be a rejection.
  - (e) A like counts as GOOD only if it was given after the pick was shown and within 24 h (needs the `k` lines).
  - (f) An opening with no play started, or with a player or network error before 30 s, gets no label.
  - (g) Time played on your other devices within 24 h counts toward the play (sync_heard). A "Continue on another device" hand-off is its own event and is never a quick exit.
- *Hypotheses.*
  - For (d): interrupted exits return to the same video within 24 h more often than other quick exits (Beta-binomial, P(difference > 0) > 0.95). That would make them false negatives that now push channels down.
  - For the others: descriptive only, i.e. how many labels change.
- *Test.* Relabel offline with versioned label code.
- *Cost.* A few flags per play (the `x` line); no network.
- *Verdict.* **Test.** All seven change the reviewed label rule, so each needs your agreement before it goes on the phone. Adopted changes go live only after the holdout, unless you agree to adopt them before the baseline.

**L4. Learner housekeeping** [W13]
- *Definition.*
  - Stop Newton's method when the largest step is below 1e-6 (a real break), and halve a step that raises the negative log-posterior.
  - Compute the Laplace covariance at the final θ.
  - If a solve or inversion fails, keep the last good model and log the failure, instead of silently returning to the prior.
- *Test.* A unit test on exported rows: the same θ̂ within 1e-6, with fewer iterations. Timing on the emulator.
- *Cost.* Lowers CPU slightly.
- *Verdict.* **Do.**

### 4.3 Cost cuts

**E1. RecLog pruning** [W17]
- *Definition.*
  - Prune when the file passes 4 MB, down to 3 MB by bytes (the newest lines), as well as 90 days and 20,000 lines. The file is then always below the trigger after a prune.
  - Read only each line's `"at"` value instead of parsing the whole JSON.
  - Storage rises by at most 1 MB per file; heavy users keep about 85-90 days.
- *Verdict.* **Do**, before the new fields. Test with a unit test and on the emulator.

**E2. FieldMask on InnerTune requests** [B-music I2; ViMusic and ViTune still use it in December 2026]
- *Hypothesis.* On the emulator, for 30 fixed seeds:
  - masked `next` and browse responses are ≥50% smaller on the wire and in JSON, and parse faster;
  - the parsed lists agree with an unmasked request made right after at least as well as two unmasked requests agree with each other. YouTube's lists change between requests anyway.
- *Guardrails.* No rise in bot checks or failed responses. If a masked answer parses to nothing, the request is repeated unmasked. After 3 such fallbacks in a day the mask is switched off for 7 days (circuit breaker).
- *Note.* The InnerTune `next` request works on the emulator (AGENTS.md).
- *Verdict.* **Test.** It cuts the 0.22-0.62 MB of JSON parsed per request (W20), probably the largest CPU saving in this plan (est. tens of ms per response on a phone).

**E2b. Streaming parse** [W20; Flow #2204]
- *Definition.* Read responses with Android's built-in `JsonReader`, keeping only the renderer objects the parsers use, instead of building the whole tree.
- *Why.* The same saving as E2 without depending on YouTube honouring the mask.
- *Cost.* Medium work.
- *Test.* Parsed lists equal to today's for 30 fixed responses; heap and time per response measured.
- *Verdict.* **Test** if E2 fails or proves risky.

**E3a / E3b. Refetch stable lists less often** [B-music I3; B-others I5]
- *Today.* A list is refetched after 24 h and used for 7 days.
- *E3a (cost).* Same seeds, but a seed's radio or related list is refetched only after 3-7 days. Fewer requests.
- *E3b (G).* Same requests, spent on seeds not yet fetched. This changes the candidates, so it is judged as G.
- *Hypothesis.* For 20-30 fixed seeds fetched daily on the emulator:
  - the top-25 rank-biased overlap (RBO, p = 0.9) between fetches 1, 3 and 7 days apart is ≥0.7;
  - lists 3-7 days old miss ≤10% of the videos uploaded in the last 7 days that a fresh list has.
- *If so.* A randomised check with a logged coin per seed (refetch or keep). Picks from kept lists must have a good-rate no worse than picks from fresh lists (relative margin 20%, Beta-binomial).
- *Verdict.* **Test** the stability first: about 2 weeks on the emulator, nothing from the phone. Adopt E3a before the baseline or after the holdout, never during them.

**E4. Smaller saves and reads** [W18, W19]
- *Definition.*
  - Write for_you.json only when it has changed.
  - Read only the last 90 days of play_events, through an index on `startedAt`. The index needs a database version bump with a Migration, and a migration test (AGENTS.md).
  - Keep play_events itself: the Music Recap you chose needs yearly history.
- *Verdict.* **Do.** Measure thread CPU time on the emulator.

**E5. Compact refit** [2.3]
- *Definition.* The refit (and the Diagnostics numbers) read log rows straight into arrays of numbers in the model's order, instead of one HashMap per row. The result is the same.
- *Cost.* Lowers peak heap at a refit from 15-20 MB to about 3-5 MB (est.).
- *Verdict.* **Do.**

### 4.4 Re-ranking and features (judged offline by OPE, then by interleaving)

**R1. Exploration dose** [W10, W11; C P7, P8]
- *Definition.* Two alternatives on the same candidates:
  - (a) posterior-mean weights instead of a Thompson draw;
  - (b) Gumbel temperature 0.25 instead of 0.35.

  A higher temperature cannot be judged offline, because the logs rarely put those items on top.
- *Question.* Is exploration expensive? With ±40% precision we cannot show that (a) and (b) are within ±10% of production. We can only detect a large cost.
- *Decision rule.* Exploration stays unless (a) or (b) gains more than 20% (80% lower bound above +20%). OPE counts today's picks only, not what exploration teaches.
- *Metric.* V_K, plus each policy's effective sample size (ESS), i.e. how much evaluation data it would leave for the future.
- *Test.* OPE on the development weeks.
- *Switch-on threshold.* The 30-row threshold matters for new users and after a history clear, not for your data now. Judge it with T1. If you agree, change it to "≥30 positives".
- *Cost.* 0.
- *Verdict.* **Test.** It is the first OPE candidate, because it needs no new signal, and it doubles as a check of the OPE machinery.

**R2. Graph as the spec says** [W15]
- *Definition.* A flat 0.5 video–channel edge, and places counted as YouTube listed them.
- *Hypothesis.* |ΔV_K| is too small to matter; then you pick whether the code or the KDoc changes.
- *Test.* On the PC, rebuild the graph from the logged fetched lists (`F` lines) and seeds, recompute only R, take every other score part from the snapshot rows, then OPE.
- *Cost.* 0.
- *Verdict.* **Test**, low priority.

**R3. Own co-listening edges, Music** [B-music I4; B-others I4; Prism MadeForYou, Namida]
- *Definition.* Seed-to-seed edges in RecGraph between songs you *chose* (not autoplay or radio continuations) within one sitting (gaps under 30 min, within ±10 plays). Weight = lift over chance, needing ≥2 meetings.
- *Separate option.* Letting the edges also join interests changes shares. That is class C and is not judged here.
- *Hypothesis.*
  - (i) In a leave-one-day-out replay, hit-rate@20 for the next day's chosen songs is higher with the edges (paired by day, sign test).
  - (ii) V_K by OPE is no lower than production; only R is recomputed.
- *Needs.* How each play started (`x` line), because play_events has no source column. So at least 4 weeks of `x` lines.
- *Cost.* One pass over ≤60 days of plays and a ≤30×30 table: about 10 ms per refresh, under 1 MB transient, nothing stored, no network.
- *Verdict.* **Test** (Music first).

**R4. Time-of-week feature** [B-flow I8; B-music I5; B-others I3]
- *Definition.*
  - Eight buckets in **local** time: weekday or weekend × morning 6-11, afternoon 12-17, evening 18-23, night. The header logs the UTC offset.
  - Feature = ln of (the candidate's interest or artist share of play time in the current bucket ÷ its overall share), shrunk toward 0 by n_b/(n_b+30). It uses plays before the page only.
  - Standardised, it is a new learner part with prior N(0, 0.2²).
  - A zero-centred prior does *not* make it inert under Thompson sampling: each list draws a random weight, which adds noise to the order. The small sd keeps that noise low; T1 measures it before shipping.
- *Hypotheses.*
  - (i) The mutual information between interest and bucket is above 0: a permutation test permuting buckets within weeks, p < 0.01.
  - (ii) Prequential log-loss on later weeks falls, and the weight's 95% interval excludes 0.
  - (iii) V_K rises by OPE.
- *Test.* (i) and (ii) entirely on the PC.
- *Cost.* 8 × ≤50 counters rebuilt at refresh (under 1 ms), plus one query of 90 days of plays (est. 5-20 ms on a phone, less with E4), plus one more learner dimension. Flow and TubeHaus claim it matters but never tested it.
- *Verdict.* **Test**, Music first.

**R5. Channel-level effects**
- *(a) Fatigue feature* [B-others I13, TubeHaus tiredness]. The number of lists in the last 7 days in which the channel's picks were seen (dwell ≥1 s) and none was opened. Standardised, prior N(0, 0.2²). *Hypothesis:* a credibly negative weight after controlling for the pick's own imp.
- *(b) Channel random intercept* [B-others I11]. A per-channel intercept with a shrinkage prior, updated after the fixed weights and Thompson-sampled like them. *Hypothesis:* the between-channel variance is credibly above 0, and prequential log-loss falls.
- *Cost.* One counter per channel, or one mean and variance per channel (under 100 KB). The update is O(rows).
- *Verdict.* (a) **Test**. (b) **Maybe**: with 100-300 positives spread over hundreds of channels, most effects would shrink to about 0.

**R6. Same-song key, Music** [B-music I1; Prism LocalRadio.sameSong; Echo trackKeyOf]
- *Definition.*
  - Key = lower-cased title with bracketed parts removed and spaces collapsed, plus the main artist key.
  - Drop a candidate whose key matches a song played ≥50% in the last 14 days.
  - Keep only the best-scoring upload of each key.
  - Today both checks use videoId only, so the music video and the Topic audio of a song you just heard both get through.
- *Hypothesis.* ≥5% of shown Quick picks share a key with a recent play or with another pick, and those picks have a lower good-rate at the same place (logistic regression with place as a nuisance term; the coefficient's 95% interval below 0).
- *Test.*
  - Descriptive, on existing logs now (RecTitleLog plus the play log).
  - Then OPE. The filtered policy only removes items, so its support is a subset of the logged one, but it needs the titles and artists of unshown candidates (snapshot titles, section 5.2).
- *Cost.* A HashSet of a few thousand short strings: under 5 ms and about 200 KB transient.
- *Verdict.* **Test.** It is the first Music candidate.

**R7. Near-duplicate titles and run spacing** [B-others I1; B-flow I4; TubeHaus; Flow #2102 and #2763]
- *Definition* (parameters fixed from the sources, not tuned):
  - Move a pick back if its title word set has Jaccard ≥0.6 with a pick already placed (both titles with ≥3 words).
  - At most 3 picks from one seed's related list or one search in any 8 places.
  - At most 2 picks of one interest in a row among O places.
  - A greedy pass with lookahead; nothing is dropped, only moved.
- *Hypothesis.* Flagged picks are ≥3% of the first K places and have a credibly negative coefficient in a logistic regression of good on place, score and the flag.
- *Test.* Descriptive (needs the snapshot's parent-seed field and titles), then OPE, then interleaving.
- *Cost.* Under 5 ms per list.
- *Verdict.* **Test.**

**R8. Word-match signal (AI plan step 1), with Flow's lessons** [B-flow I1; B-others I7; Flow #907 and #2735]
- *Definition.*
  - The feature is the overlap between a candidate's title words and the titles of its interest's seeds.
  - Each shared word is weighted by specificity², taken from a general-language word-frequency (Zipf) table of about 47 KB, not by an IDF over your own titles.
  - A single word counts only when ≥2 different watched titles contain it.
  - Phrases absorb their words, and channel names are stripped from titles.
  - Standardised, prior N(0, 0.2²).
- *Hypothesis.* Prequential log-loss on later weeks falls and the weight is credibly positive. An IDF over your own titles shows the #2735 failure: its top words appear in ≤2 of your titles.
- *Test.* A shadow test entirely on the PC from exported titles, so the phone pays nothing during the test.
- *Cost if adopted.*
  - About 47 KB of asset per language. Updates ship the whole APK, so this is downloaded again with each update.
  - ≤0.5 MB of heap during a refresh, microseconds per title.
  - You may watch in more than one language; a table per language would be needed.
- *Verdict.* **Test**, PC shadow.

**R9. Static title-vector table (AI plan step 2)** [B-flow I12; B-others I6]
- *Definition.*
  - A 128-dimension, 4-bit word-piece table that we distil ourselves from an MIT or Apache model. Flow's table is GPL-3.0; the app is now GPL-3.0-or-later as well, but a self-made table keeps the licence question simple.
  - A title's vector is the average of its pieces. Feature = cosine to the centroid of the interest's seed titles.
- *Hypothesis.* It beats R8 on prequential later-week log-loss by a pre-registered margin. Flow's only evidence is one author's replay.
- *Test.* PC shadow only.
- *Cost if adopted.*
  - About +2.4 MB of APK, downloaded again with **every** update. On the nightly channel that is several times a week, so it is a recurring network cost, not a one-off.
  - 4-8 MB of heap while loaded at a refresh.
- *Verdict.* **Maybe**, only after R8. Adopt only if the gain is clear *and* the measured heap stays ≤5 MB *and* you accept the recurring download. Otherwise reject for cost.

**R10. ACT-R recency for music seeds** [B-flow I6]
- *Definition.* B = max(0, ln Σ dt_i^(-0.5)) over the last 8 plays, with dt in hours (floored at 0.05), as the recency part of a seed's strength.
- *Hypothesis.* It predicts "played again within 7 days" with higher AUC and lower log-loss than today's clock (paired bootstrap over songs). A PC check on play_events.
- *Cost.* 8 timestamps per song, about 26 KB.
- *Verdict.* **Maybe.** If the check succeeds, it changes which seeds are fetched and the PageRank restart vector. That part is class G and needs a per-fetch randomised test, not OPE.

### 4.5 Candidate generation, composition and design options

**G1. Rotate the this-week search topics** [B-flow I9; B-others I10]
- *Definition.*
  - One of the 2 searches stays on the strongest topic.
  - The other goes to the topic with the largest mass^0.5 × min(4, 1 + hours since last searched / 12), or to a "burst" topic: ≥5 occurrences in the last 200 *watched* titles (from the library, already read at refresh) and ≥20 times as common as in the 1,000 before.
- *Hypothesis.* The weekly share of interests with at least one good pick rises, and search picks' good-rate is not lower (relative margin 20%).
- *Test.* A logged coin per search slot (which topic rule chose it), with candidates tagged by the search they came from, and the same number of requests in both arms.
- *Cost.* 0 extra requests.
- *Verdict.* **Maybe.** Search picks are few, so it needs months. Run it only when no other live test is running.

**G2. Similar artists' top songs** [B-music I8]
- *Definition.* For the 2 strongest similar artists, use their top songs (artist page, cached 7 days) instead of 60-day RSS.
- *First.* Measure how many S candidates RSS gives today (in the list headers), and the artist page's size on the emulator.
- *Verdict.* **Maybe.** Allowed only if requests and bytes do not rise.

**C1. Open-rates per place kind; adaptive pattern** [B-flow I2; B-others I2; Flow HomeLaneMix]
- *Stage 1 (on the PC, free).*
  - Kind and place are tied by the pattern (S is always every third place), so compare each kind's good picks with the number *expected from examination at its places* (step 6). Pins are kept separate.
  - Beta posteriors, shrunk toward the overall rate with 100 pseudo-cards.
  - *Hypothesis:* P(rate_k / overall > 1.5) > 0.95 for some kind, judged only once each kind has ≥15 good picks.
- *Stage 2 (only then).*
  - Shares scale by (rate/overall)², clamped to [0.5, 2], neutral until 200 seen and 15 good.
  - Judged by a switchback in blocks of several days.
  - It would also suit other users, since each phone would adapt to its own openings.
- *Verdict.* Stage 1 **Test**; stage 2 **Maybe**.

**C2. Music discovery appetite** [B-flow I7]
- First check that there is variation within you: the Spearman correlation between last week's appetite and this week's good-rate for N picks. Only then a switchback.
- *Verdict.* **Later.**

**X1. Logged random swaps** [Joachims et al. 2017, unbiased learning to rank]
- *Definition.* On 15% of refresh pages, swap the first O place with a randomly chosen later O place among the first K, and log it.
- *Why.* At temperature 0.35 the top places almost never change by chance, so position effects (step 6) and the OPE support for alternatives rest on few natural swaps. Randomised swaps give clean estimates of how much each place is examined.
- *Cost.* 0 resources; slightly worse lists on those pages. It changes what is shown, so it is your call.
- *Verdict.* **Maybe**, if step 6 finds too few natural swaps.

### 4.6 Tooling and UX

**T1. Simulated-user test bench** [B-flow I10]
- JVM tests that drive ForYouRule and MusicForYouRule over several refreshes. Used to:
  - calibrate the estimators [C E10];
  - judge R1's switch-on threshold;
  - measure the order noise a new feature's prior adds;
  - check that team draft is fair (the A/A check in step 10);
  - serve as a regression check.
- It encodes our own assumptions, so it never replaces your data.
- Phone cost 0. **Test.**

**U1. "Less of this for now"** [B-flow I11]
- Rests an interest for 7 days, learns nothing, and can be undone. A taste and UX choice for you.
- Statistically it helps: such taps would not be rejections. If you add it, log it as its own feedback type.

**U2. "Why you see this"** [Flow]
- One line per card (for example "Because you watched X", "New from a subscription").
- It helps you spot bad picks during the study. Nothing new is computed: the reason is the pick's main source and seed.

**U3. "Don't learn from this session"** [TubeHaus "Don't learn"]
- A switch that marks the next hours as not for learning: someone else using the phone, a one-off binge.
- Rows from that time are left out of labels on the phone and on the PC, and flagged in the logs.

### 4.7 Rejected

| Idea | Source | Reason |
|---|---|---|
| Replace the engine with Flow's taste-vector engine | B-flow | Several MB of heap (20k IDF keys), 26-55 requests per refresh, ~20 untested hand-set weights, #907 record |
| 12 discovery searches and channel Videos tabs on every refresh | B-flow | 2-3× the network (a search is ~56 KB on the wire, ~0.5 MB of JSON) |
| On-device transformer embeddings | B-flow #907 | RAM, CPU and battery; R9 is the light alternative |
| ListenBrainz similar recordings | B-others I15 | 2 requests per seed plus a search per track; needs a token, and the app cannot ship keys. (Separate from the ListenBrainz scrobbling you chose.) |
| Last.fm similar tracks (Echo) | B-music | Built-in API key; about 6 calls plus 15 searches |
| Tournesol random picks | B-others I14 | +1 request per refresh, not personalised; a taste feature, not part of this study |
| AI-artist blocklist (AiSList) | B-music I9 | ~1 MB per fetch, CC BY-NC licence; you already chose to hide AI-labelled videos using YouTube's own label (Feature 8) |
| Sending titles or likes to an LLM (Echo) | B-music | Against the agreed AI plan |
| Forgotten favourites inside Quick picks | B-music I6 | Already a separate shelf (MusicShelves.forgottenFavorites) |
| One radio per played song kept forever (Metrolist, InnerTune) | B-music | Unbounded storage and a request per song; E3a keeps the useful part |
| Confidence gate running on the phone | B-flow I3 | Kept as an analysis rule on the PC (section 6), not as code on the phone |
| Propensities computed on the phone | C | Monte Carlo is far too heavy for a phone; done on the PC |
| Clickbait floor | B-flow | Hand-set title heuristics, never tested |

---

## 5. Logging changes needed first

**Order of work.**
1. Fix the size limits (E1, E5).
2. Make the random draws replayable (below).
3. Add the fields.
4. Prove they suffice with an exact-replay test (section 6, step 1).

**Batching.** All new lines are kept in memory and appended when the list is saved or the app is hidden, never one write per event (AGENTS.md).

### 5.1 Existing lines, amended (always on: they fix the attribution of today's labels)

| Line | New fields | Bytes per line | Why |
|---|---|---|---|
| `o` opened | `g`, `pg` (page: 0 = refresh, 1.. = each "load more"), `p0` (original place), `sf` (surface: `h` Home card, `q` Quick picks, `nr` New releases, `ff` Forgotten favorites, `sd` Speed dial, ...) | ~47 → ~77 B | W1 |
| `s` shown | `pg`, `p0` (place when the page was made, unchanged by later removals), `ch` (64-bit hash of channel or artist key) | ~190 → ~225 B (Home), ~160 → ~195 B (Music) | W2, W7 |
| `r` feedback (new) | `id` or `ch`, `at`, `g`, `pg`, `p0` (when given from a list), `ty` (`ni`, `dis`, `dontrec`, later `less`) | ~70 B, rare | W6, W7 |

### 5.2 New data, opt-in

These sit behind the Diagnostics switch "Keep data for checking recommendations", off by default, in `noBackupFilesDir` (outside Auto Backup).
- The store is capped at 16 MB.
- Data not yet exported is never overwritten. When the store is 75% full, Diagnostics shows "Export needed". When it is full, the `C` and `F` lines pause and everything else continues.

| Line / file | When written | Fields | Size (est.) |
|---|---|---|---|
| `e` exposure | when a card leaves the screen or the visit ends | `g`, `pg`, `id`, `vis` (largest uncovered visible fraction, 0-10), `dw` (dwell in 100 ms steps, capped at 600) | ~45 B; ~7 KB a day |
| `v` visit | each visit to a list | `g`, `pg`, `at0`, `at1`, `maxp` (deepest place seen ≥50% for ≥1 s); Music also the deepest column | ~70 B, a few a day |
| `L` page header | each refresh and each "load more" | see the list below | 0.8-1.6 KB; ≤15 KB a day |
| `M` model | each refit (≤4 a day per surface) | θ̂, Cholesky lower triangle (91 values for Home, 55 for Music), 8 significant digits; rows, positives, iterations, status | ~1.5-2 KB; ≤16 KB a day |
| `C` candidate snapshot (one gzip member per page, appended to a daily file) | each page | see the list below | ~60 KB raw, ~20 KB gzipped per page; ~0.16 MB a day. For the first 7 days, all scored candidates (≤0.1-0.4 MB a day more), to check that trimming changes no top-K propensity |
| `T` candidate titles (separate gzip stream) | each page | title and channel or artist name for each `C` row | ~4-5 KB gzipped per page; ~40 KB a day. Exported only if you tick the box |
| `F` fetched list (graph inputs) | each list fetched or handed over (related, deep, radio, Related page, RSS, search, this-week, the page's free lists) | source, key (seed id or channel hash; search text hashed), `at`, ids with channel hashes (≤30) | ~0.5 KB per list; ≤50-100 KB a day. Needed to recompute R for R2, R3, R10 and G1 |
| `x` play | each play, written when it ends or after 30 s | `id`, `at`, `how` (from-list tap, other tap, autoplay, queue, resume, link, hand-off), `fl` (audio focus lost within 30 s), `so` (screen off within 30 s), `hid` (app hidden within 30 s), `err` (no start or player/network error) | ~70 B; ~1-4 KB a day |
| `k` like / unlike | each change | `id`, `at`, `on` | ~45 B, rare. Liked rows have `addedAt`, but an unlike leaves no trace |
| `h` hand-off | each "Continue on another device" (when that feature ships) | `id`, `at`, position | ~50 B, rare |
| Interleaving (live tests only) | header plus shown lines | arm ids, model ids and coin seed in `L`; `tm` (A, B or both) per shown line | +~8 B per line |

**The `L` page header** contains:
- `g`, `pg`, `at`, surface, local UTC offset `tz`;
- versionCode, rule version, a hash of the feature list;
- mode (rule or learned), and the model's `fittedAt`/`rows`/`positives`;
- the **θ draw** (13 or 10 values, full precision), the **θ seed** and the **order seed** (64-bit each);
- temperature, pattern and start slot, interest shares (≤6), pinned ids, listed count;
- **seeds** (≤40 ids with strength), and which seeds were fetched this time;
- experiment arm and coin;
- CPU ms of rank/order/fit, and requests and bytes of this refresh;
- a "don't learn" flag (U3).

**The `C` candidate snapshot** has one row per candidate:
- `id`, kind (P/S/N/O), interest index, 64-bit hash of the channel or artist key;
- source bitmask (RELATED and RELATED_DEEP told apart), parent-seed index into the header's seed list;
- the features in the model's order (11 for Home, 8 for Music, 4 decimals);
- rule score, posterior-mean learned score, and **the score actually used, at full precision**.

Kept: every placed item (≤200), plus the top 60 unplaced per queue by posterior-mean score (rule score in rule mode), at most 500 rows, plus a count of the rest.

**Code changes that come with the logs:**
- **Per-item random keys.** Each candidate's Gumbel key is computed from its own number: u_i = top 53 bits of SplitMix64(orderSeed XOR hash64(videoId)), key_i = score_i/T − ln(−ln u_i).
  - A key no longer depends on which other candidates exist, so the snapshot can be trimmed and the replay is still exact.
  - Plain Monte Carlo replays on the PC can use any generator.
- **Explicit tie-breaks.** In RecOrder, interests with equal deficit are taken in interest-index order, not in the order the candidates arrived. This only affects exact ties.
- **Own streams.** The θ draw gets its own generator, seeded from the logged θ seed. The seed-fetch draw keeps its own. The generator is a small SplitMix64 subclass of Kotlin's `Random` (about 15 lines), so replay on the PC does not depend on the Kotlin version: Kotlin only promises that `Random(seed)` repeats within one version.
- **The distribution of lists does not change** with any of these.
- **Label code versioning.** Labels are computed on the PC by versioned label code from the raw events. The phone stores no labels.
- **Housekeeping.** Snapshot rows are built with a StringBuilder (not org.json). The gzip compressor is closed after each page (`Deflater.end()`), or its native memory leaks.

**Volume.** About 0.25-0.35 MB a day in all (est.), up to ~0.7 MB a day in the first week. A 16 MB store holds about 6-7 weeks. Export every 4 weeks; the first export comes around day 10, so the full-snapshot week is safe.

**Phone cost.**
- About 5-20 ms of CPU per page to build the rows and gzip them, on the refresh's existing I/O thread.
- Under 0.5 MB transient memory.
- Exposure tracking: a few arithmetic operations per scroll frame, with frame times checked on the emulator.
- No network and no extra wake-ups.
- Measured on the emulator before a phone build: thread CPU time, peak memory and bytes per day, in the fast build.

**What the export contains.** A zip you start yourself, saved through the system file picker (like the backup export, MainActivity.kt:652). The fast build is not debuggable, so this is the only way out. It contains:
- RecLog files (`s`, `o`, `r`) and the opt-in lines above;
- the model files;
- from the database: play_events and sync_heard (plays on other devices), feedback with times, liked and saved items with `addedAt`, watch entries, subscriptions (as hashes);
- titles (RecTitleLog and `T`) only if you tick the box.

**Privacy.**
- Off by default, because other people install the GitHub builds. Only the attribution fields of 5.1 are always on.
- Kept in `noBackupFilesDir`, so outside Auto Backup and device transfer.
- Cleared with the watch history and when the switch is turned off.
- Never synced, never sent anywhere, never in logcat except counts.
- Hashes keep lines short. They are **not** anonymisation: video ids are public and reveal channels, so the export is a viewing history and should be kept like one. Search text is hashed with a per-install salt, since it is the most revealing.
- **Separate decision for you.** rec_home.jsonl, rec_music.jsonl and the for_you files are in Auto Backup today, as is the whole database with your watch history (W19). Excluding the rec files mainly protects the 25 MB Auto Backup quota. The cost is that a restored phone starts the learner from scratch. It is not a privacy gain, unless the database is excluded too.

---

## 6. The evaluation protocol, step by step

**The statistical model in one paragraph.**
- Each refresh page t has a context X_t: the candidates with their features, the pins, the seeds and the current model posterior N(θ̂_t, Σ_t).
- In learned mode the app draws θ_t from that posterior; in rule mode it uses the rule score. It then draws Gumbel keys and builds the ranked list A_t by the fixed slot pattern. This is the logging policy π0(A | X), known exactly but computable only by simulation.
- The outcome Y_{t,k} ∈ {0,1} says whether the pick at place k became "good". It is known 24 h + 10 min after the page.
- The estimand for a candidate policy π is V_K(π) = E_X E_{A~π(·|X)} Σ_{k≤K} P(Y_k = 1 | A, X).
- Under the position-based model (PBM), P(Y_k = 1 | A, X) = ε_k · γ(X, A_k): ε_k is the chance place k is examined, and γ is the chance a pick is good once examined.
- OPE estimates V_K(π) from pages logged under π0 by reweighting each logged pick by how much more or less often π would have shown it, with examination taken into account.
- Pages are clustered by day.

1. **Build and prove the logging (emulator first).** Your rule is that every step worth testing is tested on the emulator.
   - A plain Kotlin/JVM project on the PC compiles **the app's own** pure-Kotlin files (RecOrder, RecRanker, ForYouRule.order, MusicForYouRule.order, RecGraph), not copies, so the two cannot drift.
   - The test: for every logged page on the emulator, the snapshot's full-precision scores, θ and order seed must reproduce the logged order exactly. Any mismatch means a field is missing; fix it before collecting data.
   - Also measure thread CPU time per refresh, peak memory and bytes per day, before and after, in the fast build. Only then build for the phone.
2. **Export and preparation.** Export every 4 weeks; the first around day 10.
   - The PC pipeline reads the zip and computes labels with versioned code.
   - It drops the last 24 h of each export, whose labels are still pending.
   - It leaves out "don't learn" rows (U3).
   - Logs are split at app updates by versionCode and rule version.
   - Logs from before the new logging serve only for descriptive work and outcome models, never for confirmatory OPE.
3. **Baseline collection, production unchanged.**
   - Study weeks 1-4 are **development**. Weeks 1-2 also fix K by the rule in section 4.
   - Study weeks 5-8 are the **holdout**. Nobody computes the primary metric on them before step 9.
   - **Recommender freeze for weeks 1-8.** No changes to `recommend/`, to the Home and Music list screens, to label code, or to which E items are on.
     - Other features may ship (your phone is on the nightly channel). Each update is logged by versionCode.
     - Any change that touches the freeze needs your sign-off and splits the analysis.
   - Measure the real volumes and replace the planning numbers:
     - lists, seen places, openings, good picks per day;
     - scroll depth;
     - **pages with at least one good pick per day**, which sets the live-test length.
4. **Pre-registration.** Dated before the first day of study week 5, in a note in the repo or a private OSF entry, with a hash of the analysis code. You sign it. It fixes:
   - **Estimand:** V_K on refresh pages, first K non-pinned places, K by the section-4 rule.
   - **Primary estimator:** PBM-SNIPS, with clip λ = 20, unless the step-7 calibration (run on development weeks only) picks IP-SNIPS, DR or another λ. That choice is recorded before the holdout look.
   - **Screen candidates:** at most 4, each with its parameters frozen. The screen sends at most 2 to the holdout.
   - **The holdout rule** (step 9) and **the live rule** (step 10), with their simulated operating characteristics.
   - **Guardrails and tolerances:** rejections per 100 examined places and the LEFT_AT_ONCE share (live); resources +10% (emulator).
   - **Secondary metrics**, at most 5, each defined:
     - calibration (log-loss and calibration slope);
     - share of good picks from new channels;
     - distinct channels in the top K;
     - freshness (median upload age in the top K);
     - rejections per 100 examined places.
5. **Propensities, on the PC** [C E1, step 5].
   - For each page, draw θ_m from the logged posterior (θ̂, L) in learned mode; in rule mode only the Gumbels vary.
   - Replay the order M times, **only up to place K** (keeping the logged pins, the items already listed, the spacing state and the start slot), and estimate π0(i,k) = (count+1)/(M+1).
   - Start with M = 2,000 and raise it per page, up to M_max = 200,000, until every logged pair with k ≤ K has at least 100 hits.
   - Pairs still below that get the floor τ = 1/M_max and are flagged; if their weight mass exceeds 5%, the page counts as unevaluable for that candidate.
   - Target-policy probabilities π(i,k) are estimated the same way.
   - Marginal propensities (integrated over θ) are the default. Propensities conditional on the logged θ draw serve as a cross-check; both are valid.
   - Checks: the average weight at each place is about 1; look at the distribution of the propensities.
   - Cost (PC only): est. 0.1-1 s per page at M = 2,000, and minutes for the rare pages that need M_max. Roughly 1-10 CPU-hours per 1,000 pages. Never on the phone.
6. **Examination (position effects)** [C E9, step 6].
   - **Home:** the `e` and `v` lines show directly whether each place was on screen, uncovered, for ≥1 s. That observed exposure, together with P(reached place k) under the logging policy, is the main input for ε_k.
   - What remains, whether an exposed card was really looked at, is one parameter, ε_k ∝ (1+k)^β among exposed places. It is estimated three ways:
     - (a) the learner's own logpos weight;
     - (b) intervention harvesting: the same video at different places thanks to Thompson and Gumbel jitter, or X1's swaps if adopted;
     - (c) regression-EM.
   - **Music:** examination is per column (the first column, then each further column by horizontal scroll), from the `v` lines' deepest column, not a power law in the index.
   - The bootstrap in step 8 re-estimates these in every resample.
7. **Calibrate the estimators** [C E10].
   - Simulate outcomes on the real logged contexts, using a cross-fitted outcome model (fitted on other weeks) plus the examination model.
   - Using development weeks only, pick the primary estimator and λ by bias, RMSE and 95% coverage.
   - Also set the holdout margins: a policy truly 25% worse must pass step 9 at most 10% of the time.
   - Check the coverage of the day-cluster bootstrap with only ~28 clusters; if it falls short, use the studentised version, and report a week-block bootstrap as a sensitivity check.
   - Cascade estimators serve only as a top-3 robustness check. Whole-list IPS cannot be used: its weights explode.
8. **Offline screen, development weeks.**
   - Feature candidates (R4, R5, R8, R9) first pass a **prequential** shadow test. The model is refitted every 6 h on past rows only, as on the phone, and evaluated on the next rows. Log-loss must improve (paired, day-bootstrap), and the new weight's 95% interval must exclude 0.
   - Then, for each candidate policy (prequential where it uses the learner), compute ΔV̂ = V̂(π) − V̂(π0) per page, paired, with a day-cluster bootstrap of 2,000 resamples.
   - Also report ESS per place, the clipped mass and the DR-versus-SNIPS gap.
   - A policy is **not evaluable** if ESS < 50 pages or the clipped mass > 10%. It is **dropped** if the 95% upper bound of ΔV̂ is below 0.
   - The best 1-2 by point estimate go on.
9. **One look at the holdout** (a screen against large losses).
   - A candidate passes if ΔV̂ > 0 and the one-sided 80% lower bound is above −20% of baseline V_K. The margins are confirmed in step 7.
   - With one user, offline evaluation cannot prove small gains; with ±40% precision, a 95% non-inferiority bound at −10% would need an estimated gain of about +30%.
   - Any offline claim of *superiority* uses Holm across the candidates. Confirmation comes in step 10.
10. **Live confirmation: kind-aware team-draft interleaving** [C, interleaving].
    - **Arms.** Production A against candidate B, on the same snapshot and pins.
      - Each draws its own weights from its own posterior (Thompson) and its own Gumbels. The exception is when the candidate *is* an exploitation change (R1a).
      - Both models refit every 6 h on the same rows, so neither is handicapped by a stale model.
    - **Team draft.** The agreed pattern is walked as usual.
      - At each place, the team with fewer picks so far picks; when the counts are equal, a logged coin decides.
      - The picking team takes its best item, not already placed, that matches the place's kind and passes channel spacing.
    - **Credit.** A good pick anywhere on the refresh page credits its team; the top-K-only result is reported as secondary. Rejections are tallied per team as a guardrail. Per page: a win, a tie or a loss.
    - **Before going live:**
      - An A/A check in T1 on real snapshots with a position-biased click model (B = A with other draws) must give P(B wins) ≈ 0.5. This checks that team draft stays fair with kind places and spacing.
      - Re-run the simulation below with the measured rate of untied pages per day.
    - **Rule.** q is the share of untied pages that B wins, with posterior Beta(1+w_B, 1+w_A).
      - Look weekly.
      - **Adopt** when P(q > 0.5) > 0.995.
      - **Stop for no useful difference** from week 4 when P(q > 0.55) < 0.05.
      - The maximum is 10 weeks.
    - **Simulated operating characteristics** (est.; weekly looks, 10-week cap, day-to-day variation in preference). Each cell is the chance of adoption.

      | Untied pages a day | q = 0.5 (false adoption) | q = 0.6 | q = 0.65 | q = 0.7 |
      |---|---|---|---|---|
      | 1 | 2% | 27% | 59% | 83% |
      | 1.5 | 3% | 41% | 78% | 96% |
      | 2 | 3% | 51% | 88% | 99% |
      | 3 | 3% | 70% | 97% | 100% |

      Median week of adoption: 4-6. The futility stop ends 34-57% of no-difference tests early, and fewer than 1% of 65:35 tests. For comparison, a looser "P(q > 0.5) > 0.95" with weekly looks would falsely adopt 17-19% of the time.
    - **Scope.** It runs only when the opt-in switch is on, so other users are untouched. Diagnostics hides the counts until the end, so you stay blind. One live test at a time.
    - **Phone cost.** 1-10 ms per refresh (est.): one more weight draw, scoring and ordering.
11. **Candidate-generation changes** [C E11, step 11].
    - (a) On the PC: the recall of good watches found outside the lists (search, Subscriptions, links), from data already fetched.
    - (b) Randomised inclusion with a logged coin **per fetch** (seed or topic), candidates tagged by the coin of the list they came from, and the new requests replacing existing ones. Alternatively, week-long blocks with a washout at least as long as the cache life.
    - (c) Results split by source.
    - Removing or reweighting an *existing* source can be judged by OPE from the snapshots.
12. **Composition changes (C1 stage 2, C2).** A switchback:
    - a logged coin per block of 3-4 days, with the first day of each block discarded as washout, and the arm hidden;
    - analysed by block;
    - only for expected effects of about +50% or more, because it takes months [Bojinov et al. 2023].

    Carryover through impressions, seeds and the learner's refits is the main threat; that is why the blocks are long.
13. **Decision and versioning.**
    - Report the primary result, the guardrails and the secondary metrics (Benjamini-Hochberg).
    - You decide.
    - If adopted:
      - update the rule's KDoc and bump the version (ForYouRule v7, MusicForYouRule v6);
      - a changed list of learner features triggers a refit, because a saved model with other names is ignored;
      - update the tests and AGENTS.md.
    - The header logs the new version, so the next round starts cleanly.
    - **The holdout is used once.** The next round collects new holdout weeks.

**Uncertainty.**
- Inference is by day-cluster bootstrap of paired per-page differences, because lists on one day share mood and labels. Its coverage with few clusters is checked in step 7.
- Monte Carlo error is controlled by the 100-hit rule.
- Logging is adaptive (refits every 6 h). IPS with known propensities stays unbiased; if weights grow over time, use adaptively weighted intervals (Hadad et al. 2021).
- The Laplace posterior is checked by posterior-predictive coverage.

**Multiple comparisons and analyst freedom.**
- One primary metric.
- At most 4 screened candidates, with parameters frozen and each variant counted.
- At most 2 at the holdout, Holm for superiority claims.
- Benjamini-Hochberg for secondary metrics.
- Guardrails tested one-sided.
- One live test at a time, with sequential looks calibrated by simulation.

---

## 7. Timeline

All numbers below are planning assumptions [C, sample size] until step 3 measures them:
- ~150 Home places seen a day;
- 6-8 lists a day;
- ~3% good, so ~4-5 good picks a day, possibly fewer after L1 removes double counts;
- about 1.5-3 pages a day with a good pick that would decide an interleaving comparison (est.).

The Music rates are unknown.

| Phase | Study weeks | Work | Data needed | Phone cost |
|---|---|---|---|---|
| 0 | before | You agree to the plan. E1, E4, E5 and L4 built and tested on the emulator. E2/E2b and E3a measured on the emulator (E3a needs ~2 weeks of daily fetches). Decide L1's live label code and whether any E item is adopted before the baseline | none | lower than today |
| 1 | about 1-2 calendar weeks before week 1 | Logging (section 5), per-item random keys, exact-replay test on emulator data, CPU/memory/bytes measured, export tested; GitHub build; you switch logging on | emulator only | +5-20 ms per list, 0.25-0.35 MB a day, opt-in |
| 2 | 1-4 (**development**, freeze) | First export ~day 10. PC-only work without propensities: R6 and R7 descriptive shares, the R4 mutual-information test, R3 day replay (needs 4 weeks of `x` lines), R10 AUC, C1 stage 1, L2 and L3 relabelling, R8 prequential shadow | ≥4 weeks; ~130 positives (est.) | same |
| 3 | end of week 4 | **Pre-registration, signed before week 5 starts.** Then propensities, examination model, estimator calibration, development screen (R1, R6, R7, then features) | development weeks | 0 (PC) |
| 4 | 5-8 (**holdout**, freeze continues) | Holdout collected; one look a day after week 8 ends | 4 more weeks; V̂ to about ±40% relative [C] | same |
| 5 | ~9-18 | Interleaving of the best candidate (at most 10 weeks), then possibly the second. Freeze lifted except for the arms under test | see the table in step 10 | +1-10 ms per refresh |
| 6 | ~19+ | Decision, version bump; next round (features R4, R5a, R8; G1) with new holdout weeks; possibly a switchback for C1 stage 2 (3+ months, only for large effects) | per round | same as above |

**Why not a plain A/B test?**
- At a 3% good rate, a +20% lift needs about 13,900 seen places per arm, or 19,500 with clustering: roughly 260 days at 75 places per arm a day.
- +50% needs ~47 days; +100% needs ~14 days [C].
- Hence offline screening plus paired interleaving, which compares both rules on the same page and removes most of the day-to-day noise.

---

## 8. Risks and limits

- **One user.** Results describe your taste in this period, but rule changes reach everyone who installs the builds. Prefer three kinds of change:
  1. measurement fixes;
  2. features the learner on each phone can weigh, with small zero-centred priors;
  3. adaptive mechanisms that each phone estimates for itself (C1).

  Avoid constants tuned to you. Experiments run only on phones that opted in.
- **Small numbers.** Only large effects can be detected. Expect many "no clear difference" results, which do not mean "no effect". The best of several offline candidates is likely to look better than it is (winner's curse); hence the holdout and the live confirmation.
- **Feedback loops.** The learner trains on its own lists. Seeds, impressions and quick exits all depend on past lists. OPE is a one-step approximation and ignores long-term effects such as seed drift and discovery (Chaney et al. 2018; Jiang et al. 2019). Track the 30-day new-channel conversion over time.
- **Near-determinism and positivity.** Temperature 0.35 makes the top places nearly fixed, which means low ESS for alternatives. X1 is the remedy if it matters. Pins, the pattern and shares are deterministic, so composition changes cannot be judged offline.
- **New features add randomness.** Under Thompson sampling, a new zero-centred weight still varies from list to list. Small priors on standardised features keep this low; T1 measures it.
- **Model assumptions.** PBM and item-position independence are approximations. Opening a video leaves Home (satiation), so outcomes within a list are correlated; use the top-3 cascade check and cluster-level inference. Scroll depth itself depends on list quality.
- **Several devices.** Plays, likes and feedback arrive from your laptop through sync, and "Continue on another device" moves viewing between devices. L3(g) and the export of sync_heard handle the plays; hand-offs need their own `h` events.
- **Non-stationarity.** Exams, holidays and changing taste. Block by day, compare paired, and never compare one month's baseline with the next month's treatment.
- **App updates during the study.** The nightly channel brings frequent updates. The freeze protects the recommender; other changes (layout, new shelves) are split by versionCode and can still shift examination.
- **You are both experimenter and subject.** Interleaving is blind by construction; switchback arms are hidden until the end.
- **YouTube changes.** Related lists, InnerTube response shapes, FieldMask support and bot checks can change during the study. Logs straddling a change are split by date and version. E3a's stability measurement may not hold later.
- **Replay fidelity.** It relies on the per-item keys, full-precision scores, the rule version in the header and the same feature names. A logging bug that the replay test cannot see (for example a wrong surface code) would bias labels, so the new fields need unit tests.
- **Laplace posterior with few positives.** Thompson draws may be miscalibrated; check posterior-predictive coverage.
- **What the emulator can and cannot show.** It checks code paths, replay, CPU, memory and bytes, but not your taste. All outcome data comes from your phone. Absolute phone costs remain estimates until checked there.
- **Privacy.** The new logs are a detailed viewing history. They are opt-in, local, kept out of backups, exported only by you and cleared with the history. Hashing shortens them but does not anonymise them.
- **Resource creep.** Every adopted change must pass the resource guardrail: +10% CPU ms, peak memory, requests and bytes per refresh, measured on the emulator. Anything over it is rejected, whatever its V_K gain. Assets count with every update download, since updates are full APKs.

---

## Appendix A. Glossary

**App terms**
- **List / refresh page / "load more" page.** A refresh builds a new list of up to 200 picks (page `pg` = 0). "Load more" appends up to 100 (pg = 1, 2, ...). **Generation `g`** numbers the refreshes.
- **Place.** A position in the list, counted from 0, pins included.
- **Pin.** A fresh subscription upload put first, the same under every policy.
- **Pattern O/S/N.** Which kind of pick each place takes: O = best of an interest, S = subscription upload, N = channel new to you.
- **Queue.** The candidates of one kind (and one interest, for O), sorted once by a random draw.
- **Interest.** A group of seeds; **share** is its target fraction of O places.
- **Seed.** A video or song you engaged with, used to find candidates.
- **Candidate.** Anything that could be listed.
- **Score parts / features.** The numbers a score is made of (sub, rel, pop, chan, imp, ...).
- **Rule mode / learned mode.** Ordering by the hand-made rule score, or by the learned model's log-odds.
- **θ (theta) draw.** The learned model's weights drawn from its posterior for one page (Thompson sampling).
- **Gumbel order.** Sorting by score/T + Gumbel noise. It is the same as drawing without replacement with probabilities ∝ e^(score/T) (Plackett-Luce). T = 0.35 is the temperature.
- **Shown / seen / exposure.** A pick on screen; with L2, at least half uncovered for at least 1 s.
- **Opened.** Tapped from the list.
- **Good.** Opened and watched long enough, or liked (section 2.1).
- **k (impressions).** How many earlier lists showed a pick unopened.
- **Quick exit.** Opened and left within 30 s and 25%.
- **RecLog / RecTitleLog.** The app's files of shown and opened picks, and of their titles.
- **Database (Room).** The app's on-phone database: library, plays, feedback.
- **Emulator.** The Android phone simulator on the PC.
- **Fast build.** The optimised build that goes on your phone.
- **Nightly channel.** Your phone gets every pushed build.
- **InnerTune / MWEB / RSS.** The YouTube data sources the app asks for related lists, searches and channel uploads.
- **FieldMask.** A request header that asks YouTube to leave out unneeded parts of an answer.
- **Auto Backup / noBackupFilesDir.** Android's backup to Google Drive, and the app folder it skips.

**Statistical terms**
- **π0, π.** The logging (production) policy and a candidate policy: distributions over ranked lists given a page's context.
- **Propensity π0(i,k).** The probability that π0 puts item i at place k; here estimated by Monte Carlo replay.
- **V_K.** Expected good picks among the first K non-pinned places of a refresh page.
- **PBM.** The position-based model: P(good) = P(place examined) × P(good once examined).
- **IP.** The item-position estimator: weights each (item, place) pair separately.
- **SNIPS.** Self-normalised inverse propensity scoring.
- **DR.** Doubly robust: an outcome model plus weighted corrections.
- **SWITCH.** Uses the outcome model where weights are too large.
- **Clipping λ.** The cap on weights.
- **ESS.** Effective sample size of the weights: how many unweighted pages they are worth.
- **Cross-fitting.** Fitting the outcome model on other weeks than the ones it is used on.
- **Prequential.** At each time, use only a model fitted on earlier data.
- **Team-draft interleaving.** Two rankers take turns filling one list; the ranker whose picks are opened wins the page.
- **Untied page.** A page whose good picks favour one team.
- **q.** B's share of untied pages.
- **HDI / ROPE.** Highest-density interval; the region of practical equivalence.
- **Switchback.** Alternating whole time blocks between arms.
- **Holm / Benjamini-Hochberg.** Corrections for testing several hypotheses (family-wise error / false discovery rate).
- **RBO.** Rank-biased overlap of two ranked lists.
- **AUC, log-loss, Brier score.** Measures of how well predicted probabilities fit outcomes.

**References.**
- Radlinski, Kurup & Joachims 2008 and Chapelle et al. 2012: team-draft interleaving.
- Li et al. 2018: OPE of rankings with click models (PBM-IPS).
- Wang, Agarwal & Dudík 2017: SWITCH.
- Joachims, Swaminathan & Schnabel 2017: randomised swaps.
- Agarwal et al. 2019: intervention harvesting.
- Wang et al. 2018: regression-EM.
- Hadad et al. 2021: adaptively weighted intervals.
- Bojinov, Simchi-Levi & Zhao 2023: switchbacks.
- Chaney et al. 2018; Jiang et al. 2019: feedback loops.
- Peduzzi et al. 1996: events per variable.

---

**Paths referred to.**
- Code: app/src/main/java/com/example/recommend/ (RecRanker.kt, RecLearner.kt, RecLog.kt, RecGraph.kt, ForYouRule.kt, ForYouRepository.kt, MusicForYouRule.kt, MusicForYouRepository.kt, MusicShelves.kt).
- Screens: app/src/main/java/com/example/ui/screens/ (HomeScreen.kt, MusicScreen.kt).
- Database: app/src/main/java/com/example/data/OfflineEntities.kt and LibraryEntities.kt.
- Backup rules: app/src/main/res/xml/backup_rules.xml and data_extraction_rules.xml.
- The desktop benchmark and the interleaving simulation behind step 10's table were working files and are not kept in the repository; the fixes' own measurement is RecHousekeepingTest (run with REC_MEASURE=1).

---

## Appendix B. Problems the review found in the first draft

The critic's list of what was wrong with the first draft and how this version fixes it, kept for transparency.

#### Critical (as written, the plan fails or misleads)

1. **The exact-replay test (step 1) cannot pass with the proposed fields.**
   - (a) θ and features are rounded to 3 decimals (RecLog.kt:39 already rounds features). The order key is score/0.35 + Gumbel. Rounding moves keys by about 0.01, while adjacent keys in a queue of 50-100 items are usually 0.1-0.3 apart. That means several swaps per page (est.).
   - (b) All queues take Gumbels from one stream, in sequence: subscriptions, then new, then each interest in first-appearance order (code, RecGraph.kt:214-219). Trimming unplaced candidates from the C snapshot therefore shifts every later draw.
   - (c) Interest ties in `takeOther`/`takeAnyFirst` are broken by map insertion order, which is the candidate input order (code, RecGraph.kt:236-259).
   - **Fix.**
     - Give each item its own Gumbel key: u_i from SplitMix64(orderSeed XOR hash64(videoId)). A key then does not depend on which other items exist, so trimming is safe.
     - Log the score actually used per row, and the θ draw, at full precision.
     - Break interest ties explicitly by interest index.
     - The distribution of lists does not change.

2. **The interleaving rule does not match its sample sizes.**
   - "P(q>0.5)>0.95 and the 95% HDI outside [0.45,0.55]" is in effect P(q>0.55)>0.975. The "~85 / ~194 untied pages" belong to a plain P(q>0.5) rule.
   - Simulated with weekly looks, at 2 untied pages a day:
     - 65:35 is adopted 79% of the time and 60:40 only 38%; at 1 a day, 51% and 24%.
     - The "HDI inside the ROPE" futility stop needs about 400 untied pages, so it can never fire within 10 weeks.
     - A plain P(q>0.5)>0.95 with weekly looks falsely adopts 17-19% of the time.
   - **Fix.**
     - Adopt when P(q>0.5)>0.995 at a weekly look (false adoption 2-3%; power at 65:35 is 59-97% for 1-3 untied pages a day).
     - Stop for futility from week 4 when P(q>0.55)<0.05. This stops 34-57% of no-difference tests early and under 1% of 65:35 tests.
     - Say plainly that 60:40 is usually missed within the cap.

3. **The holdout screen cannot be passed.** With ±40% precision, "95% lower bound > −10%" needs a point estimate of about +30% or more, so almost every candidate fails and the look decides nothing.
   - **Fix.** The holdout only guards against large losses. Pass when ΔV̂ > 0 and the one-sided 80% bound is above −20%. Confirm by the step-7 simulation that a truly 25%-worse policy passes at most 10% of the time, and measure the real precision of the paired ΔV̂ on development weeks, since it may be tighter than ±40%.

4. **OPE of learned-feature candidates is in-sample.** A model fitted on the development weeks and evaluated on the same weeks is credited with outcomes it has already seen.
   - **Fix.** Use prequential target policies: at each page, the candidate model is the one refitted (every 6 h, like production) only on rows labelled before that page. The shadow log-loss uses the same rolling origin.

5. **The export lacks the data that labels and replays need.**
   - Labels need: play_events, sync_heard, feedback with times, liked and saved items with addedAt, watch entries and subscriptions.
   - Replaying rank() also needs the user signals: impressions, quick-exit channels, dislikes, exclusions and starred channels.
   - **Fix.**
     - List what the export contains.
     - Redefine the R2/R3/R10 replays as "recompute only the score part the candidate changes, and take every other part from the C rows."

6. **Titles of unshown candidates are missing.** R6, R7, R8 (and R9 in OPE) need titles and artists of candidates that the target policy may move into the top K. RecTitleLog holds only picks that were shown.
   - **Fix.** Keep title and artist of the C-snapshot rows in the opt-in store (~4-5 KB gzipped per page, est.), and export them only if the box is ticked. Without them, R6-R9 can only be checked on rows that were shown.

7. **Exposure cannot go on `s` lines.** An `s` line is written when a pick first appears (code, ForYouRepository.kt:260-273), before any dwell exists.
   - **Fix.** Write a separate `e` line per (g, pg, id) when the card leaves the screen or the visit ends.

8. **The ring buffer overflows before the first export.** The first week's full snapshot adds ≤0.4 MB a day; 4 weeks at 0.25-0.35 MB a day add more. Together that is about 9-12 MB, over the 10 MB cap. The ring would drop exactly the week needed to check trimming.
   - **Fix.**
     - Raise the cap to 16 MB.
     - Never overwrite data that has not been exported: pause the C/F lines and show "Export needed" in Diagnostics.
     - Do the first export around day 10.

#### Major

9. **Some label errors are not covered.**
   - (a) An opening whose video never started (network error, bot check) has listened = 0, so it becomes LEFT_AT_ONCE with weight 1.5 (code, RecRanker.kt:226-232).
   - (b) Plays on other devices are left out of labels (code, `playsSince` reads only play_events) but count for seeds (`listenedTotals` includes sync_heard). The approved "Continue on another device" would turn every hand-off into a quick exit.
   - (c) A like given at any time, even before the pick was shown, makes an opened pick GOOD. The liked set is read at fit time (code, RecLearner.kt:88-89, RecRanker.kt:231).
   - (d) `bg` lumps a user's choice to leave the app together with interruptions such as a call.
   - **Fix.** Add L3 (e)-(g) and split `bg` into three flags (audio focus lost, screen off, app hidden).

10. **W7 cannot be fixed as planned.** "Don't recommend channel" (HIDE_CHANNEL) targets a channel, and `s` lines carry no channel.
    - **Fix.** Add a 64-bit channel hash `ch` to `s` lines, always on.

11. **No recommender freeze.** Your phone is on the nightly channel, which gets every push. Any change to `recommend/`, the list UI, the label code, or the adoption of E2/E3 during the baseline changes the policy and how cards are examined.
    - **Fix.**
      - Freeze those for study weeks 1-8.
      - Decide L1's live label code and E2/E3 before logging starts.

12. **"Zero-centred prior, so it does nothing unless the data support it" is false under Thompson sampling.** Every list draws the new weight from N(0, 0.5²). That adds score noise of sd 0.5·|feature|, which reshuffles lists from the first day at temperature 0.35.
    - **Fix.**
      - Standardise features.
      - Give new parts a smaller prior sd (about 0.2).
      - Measure the extra rank noise with T1 before shipping.

13. **Interleaving design details.**
    - (a) "A coin at each place" is not team draft. The standard rule: the team with fewer picks picks next, and a coin decides when the counts are equal.
    - (b) A frozen B against a refitting A gives B a stale model. Both should refit on the same rows on the same schedule, or both stay frozen.
    - (c) B must draw from its own posterior (Thompson), except when the candidate is the exploitation change itself (R1).
    - (d) State the credit region: the whole refresh page, with the top K as a secondary result.
    - (e) Check that team draft stays fair under position bias and kind constraints: an A/A simulation on real snapshots (T1) before going live.
    - (f) Pages on the same day are correlated, so simulate with day-to-day variation.

14. **G-class coins leak through the caches.** Fetched lists live 1-7 days and feed both arms.
    - **Fix.** Randomise per fetch (seed or topic) and tag candidates by origin, or use week-long blocks with a washout at least as long as the cache life.

15. **E3 is not a cost cut as written.** It keeps the same requests and covers more seeds.
    - **Fix.**
      - Split it into E3a (same seeds, fewer requests: a cost cut) and E3b (same requests, more seeds: class G).
      - Add a freshness check, since stale lists miss new uploads.
      - Randomise which seeds are refetched.

16. **C1 stage 1 confounds kind with place.** S is always every third place and N sits at fixed places.
    - **Fix.**
      - Compare rates adjusted for examination.
      - Require at least 15 good picks per kind, not "≥200 seen" (about 6 good picks at 3%).

17. **The Music position model is wrong.** Quick picks is a grid of 4-row columns with the next column peeking in (code, MusicScreen.kt:513-519), so a power law in the index does not fit.
    - **Fix.** Model examination per column, from the `v`/`e` lines.

18. **The E2 test design ignores YouTube's own churn.** Two unmasked requests already differ.
    - **Fix.**
      - Compare masked against unmasked back-to-back, measured against the agreement between two unmasked requests.
      - Add a guardrail on bot checks and failures, plus a circuit breaker.
      - Add E2b, a streaming parser (`android.util.JsonReader`), which does not depend on YouTube honouring the mask.

19. **Too much freedom to tune before testing.** R7 (0.6, 3 of 8, 2 in a row), R4 (30), R8 and G1 all have thresholds that could be tuned on development V_K.
    - **Fix.** Freeze the parameters from the sources or from analyses that do not use outcomes, and count each variant as its own candidate.

20. **The primary estimator is inconsistent.** Section 4 says PBM-SNIPS; steps 4 and 7 say "chosen by calibration".
    - **Fix.** Default to PBM-SNIPS. Step 7 may switch, and the switch is recorded before the holdout.

21. **Inference needs care.**
    - (a) 28 day-clusters is few, and a percentile bootstrap undercovers. Check coverage in step 7 and add a week-block bootstrap as a sensitivity check. Re-estimate position effects inside each resample.
    - (b) The propensity floor τ is undefined. Set τ = 1/M_max.
    - (c) The Monte Carlo cost is understated: up to 200,000 full 200-place replays per page is tens of CPU-hours per 1,000 pages. Replay only the first K places plus the spacing state.
    - (d) Offline guardrails on rejections are noise, since rejections come at a few a week. Check them live.

22. **V_K is ambiguous.**
    - Use refresh pages only: "load more" pages start after place 200 (code).
    - Count the first K non-pinned places, but model examination by absolute place.
    - Fix the rule for choosing K now.
    - R3's "edges also join interests" changes shares, so it is class C. R4 needs the local time zone in the header.

#### Resource honesty

23. **Gzip memory and cost.** Deflater uses about 256 KB of native memory, so say "under 0.5 MB", and call `end()`. Build snapshot rows with a StringBuilder, not org.json.
24. **L2's visibility runs every scroll frame.** Quantise to tenths and check frame times.
25. **R9's +2.4 MB is paid on every update.** Updates are full APKs and the nightly channel brings several a week, so it is recurring network. R8's 47 KB per language is the same, but small.
26. **R4 adds a query per refresh** (90 days of plays, est. 5-20 ms). State it.
27. **Two cheap cost cuts are missing.**
    - E5: the refit parses up to 15,000 rows into HashMaps, which is the plan's own 15-20 MB transient; compact arrays would remove most of it (code, RecLog.read).
    - E1's prune parses every line as JSON (code, RecLog.kt:125-132); it only needs the `at` value.
28. **Volumes are inconsistent** (0.2 vs 0.2-0.3 MB a day), and the first week was left out.
29. **W19 is mostly not about privacy.** Auto Backup already includes the Room database with the whole watch history and play log (code, res/xml rules exclude only gemini_key.xml and sync.xml). The real issues are the 25 MB Auto Backup quota (above it, Android stops backing up the app) and what a restore keeps.

#### Omissions

30. **Randomised swap interventions are missing** (Joachims et al. 2017). At temperature 0.35 there are few natural swaps among the top places, so step 6(b) and the OPE support will be thin. Add X1 as an option.
31. **Zero-cost items from the surveys were not carried forward:**
    - per-card "why" lines (sanity checks);
    - "Don't learn" (label hygiene);
    - session fatigue within a sitting, which k does not cover.
32. **Small spec errors.**
    - k is a chain count. It grows while no more than 3 days pass between showings and resets after 3 days unseen or on opening (code, ForYouRule.kt:578, ForYouRepository.kt:396-406). It is not "lists in the last 3 days".
    - Candidates with a rule score ≤ 0 are dropped even in learned mode (code, ForYouRule.kt:579-580).
33. **Hashing is not anonymisation.** Video ids are public and reveal channels, so treat the export as a viewing history.

#### Readability for a statistics PhD

34. Several things are undefined for a reader without [C] or the code: the code labels (P#, LR#, E#), app jargon (InnerTune, Room, filesDir, fast build) and the data-generating process.
    - **Fix.**
      - Add a formal model of the logging (section 6, start).
      - Add a glossary (Appendix A).
      - Define every symbol where it is first used.
