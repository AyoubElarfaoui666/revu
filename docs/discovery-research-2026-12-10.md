# Discovery research and implementation notes

## Sources

- [YouTube: how feeds work](https://support.google.com/youtube/answer/18323430?hl=en-113) describes Home, subscriptions, Music and Live as distinct feeds, with subscriptions presenting new content from followed channels.
- [YouTube: manage recommendations and search results](https://support.google.com/youtube/answer/6342839?hl=en) describes watch and search history and user feedback as controls on recommendations.
- [YouTube: search filter changes](https://support.google.com/youtube/blog/400586735/changes-to-youtube-search-filters-to-improve-content-discovery?hl=en-AU) describes content types and search refinements.
- [Meta: how Instagram suggests new content](https://engineering.fb.com/2020/12/10/web/how-instagram-suggests-new-content/) discusses freshness, engagement, candidate generation, and starting with popular content when little is known.
- [Meta: Facebook's video delivery system](https://engineering.fb.com/2024/12/10/video-engineering/inside-facebooks-video-delivery-system/) describes adapting video ranking to recent viewing and interaction signals and diversifying results.
- [TikTok: why a video is recommended](https://newsroom.tiktok.com/learn-why-a-video-is-recommended-for-you?lang=en) describes signals including viewing, likes, searches, follows and negative feedback.

These are public descriptions, not access to any platform's internal ranking code, training data, APIs, or authenticated user account.

## Rivu implementation

Rivu uses public search, channel and related-video candidates from its pinned NewPipe extractor. Home requests a bounded selection of followed and recently watched channels, combines their uploads with public results and related videos, and favors unwatched uploads from locally followed channels. Results are deduplicated by canonical video URL and creator runs are diversified. Music and other topic feeds start from public topic results and can add a search based on matching recent local activity. Live refreshes when entered and keeps only items the extractor marks as active broadcasts, including candidates from relevant channels. Subs remains a chronological feed of locally followed channels.

The on-device model derives bounded topic and creator weights from the local library and viewing feedback. Meaningful viewing, likes and saves are positive signals; explicit Not interested feedback and quick Short skips are negative signals. Recent events carry more weight, the two viewing formats remain separate, and user searches are a weaker signal. Unknown or brief interactions are not treated as strong positive feedback. The model is a small content-based ranking model, not a neural network or YouTube's recommendation system. Clearing watch history clears viewing signals; likes, saves and local subscriptions remain separate. Exported libraries contain the locally stored signals.

NewPipe's pinned search handler supports catalog-level All, Videos, Channels and Playlists filters. Shorts, Live, date, duration and sort refinements are applied to loaded results. A Live search also adds “live” to the underlying query when needed to find more relevant candidates. When a locally refined result set is sparse, Rivu fetches at most three continuation pages automatically and leaves further pages available through Load more. A result without the necessary metadata is not guessed to match. Upstream changes, region restrictions, missing metadata, network failures and rate limiting can affect results.

Thumbnail warming uses a small delayed, cancellable batch; cached Home cards are still subject to their existing expiration. This is an implementation strategy rather than a guarantee of faster loading under all conditions.
