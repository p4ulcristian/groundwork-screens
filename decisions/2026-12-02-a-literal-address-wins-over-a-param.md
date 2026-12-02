# A literal address wins over a param in the same place

Sentinel has `/server/box` beside `/server/:unit`, both fitting `/server/box`, and its links in
Discord and mail can't change. reitit refused the pages ("conflicting route paths"), so the start
threw. Now the router takes conflicts and is built with the pages in order of how many params
their address has, fewest first (then the address, then the name, so the order never depends on a
map's): the literal page is matched first, as Sentinel's own router did before it moved here.
