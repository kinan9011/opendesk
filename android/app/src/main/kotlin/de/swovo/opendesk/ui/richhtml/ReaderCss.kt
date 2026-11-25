package de.swovo.opendesk.ui.richhtml

/**
 * The reader's rules for stored articles, entries and wiki pages, added after the base rules of the sandboxed document. Plain CSS with no
 * `url()`, no `@import` and no font: the document's policy forbids them anyway. Colours are translucent greys and tones so the one set reads in
 * the light and dark theme.
 */
object ReaderCss {
    private const val BASE = """
html,body{font-size:16px;line-height:1.6}
h1{font-size:1.6em;margin:1.1em 0 .4em}h2{font-size:1.3em;margin:1em 0 .4em}h3{font-size:1.1em;margin:1em 0 .3em}
p{margin:.6em 0}ul,ol{padding-left:1.4em}li{margin:.2em 0}
code{font-family:monospace;font-size:.92em;background:rgba(127,127,127,.15);padding:.1em .3em;border-radius:3px}
pre{background:rgba(127,127,127,.12);padding:10px 12px;border-radius:6px;overflow-x:auto;white-space:pre-wrap}pre code{background:none;padding:0}
hr{border:0;border-top:1px solid rgba(127,127,127,.35);margin:1.2em 0}
table{border-collapse:collapse}th,td{border:1px solid rgba(127,127,127,.35);padding:4px 8px;text-align:left}
img{border-radius:4px}
"""

    const val ARTICLE: String = BASE

    const val WIKI: String = BASE + """
div[data-type=callout]{background:rgba(127,127,127,.12);border-radius:6px;padding:10px 12px;margin:.8em 0}
div[data-type=columns]{display:flex;gap:12px;flex-wrap:wrap}div[data-type=column]{flex:1 1 140px;min-width:0}
details{margin:.5em 0}summary{cursor:pointer;font-weight:600}
ul[data-type=taskList]{list-style:none;padding-left:0}li[data-type=taskItem]::before{content:"\2610\00a0"}li[data-type=taskItem][data-checked=true]::before{content:"\2611\00a0"}
li[data-type=taskItem][data-checked=true]{opacity:.65;text-decoration:line-through}
span[data-comment]{background:rgba(250,204,21,.25)}
[data-color=gray]{color:#6b7280}[data-color=brown]{color:#92400e}[data-color=orange]{color:#c2410c}[data-color=yellow]{color:#a16207}[data-color=green]{color:#15803d}
[data-color=blue]{color:#1d4ed8}[data-color=purple]{color:#7e22ce}[data-color=pink]{color:#be185d}[data-color=red]{color:#b91c1c}
[data-bg=gray]{background:rgba(107,114,128,.18)}[data-bg=brown]{background:rgba(146,64,14,.18)}[data-bg=orange]{background:rgba(234,88,12,.18)}[data-bg=yellow]{background:rgba(234,179,8,.22)}
[data-bg=green]{background:rgba(22,163,74,.18)}[data-bg=blue]{background:rgba(37,99,235,.18)}[data-bg=purple]{background:rgba(147,51,234,.18)}[data-bg=pink]{background:rgba(219,39,119,.18)}[data-bg=red]{background:rgba(220,38,38,.18)}
a[data-type=page],a[data-type=ticket],a[data-type=contact]{text-decoration:underline}
[data-type=mention]{background:rgba(124,58,237,.15);border-radius:3px;padding:0 .2em}
sup[data-type=footnote]{color:inherit}div[data-type=footnotes]{border-top:1px solid rgba(127,127,127,.35);margin-top:1.2em;font-size:.9em}
"""
}
