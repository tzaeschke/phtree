# `getAllPairs()`: current state and next steps

State of 2026-12-31. Started from this TODO in the CHANGELOG (added with #46):

> TODO getAllPairs function (with callback, e.g. for getGeomActive()?)
>  -> Should avoid a lot of conversion.

`getAllPairs()` finds all pairs of boxes that intersect, for example for collision detection. Before, this
needed one `queryIntersect()` per box, with conversion from/to `double`, a search from the root for every
box, and every pair was found twice.

## Where things are

| Branch | Content | State |
|---|---|---|
| `fix/57-get-all-pairs` | Combined version, v13 traversal, v13 iterator, simple version | **Not committed**, based on `85f6752` (#56) |
| `fix/57-get-all-pairs-hierarchy` | `989e7f5` simple version, `ffaa11d` temporary hierarchy | Committed locally, not pushed |

There is no pull request yet. The CHANGELOG entry already links to #57, which was the next free number.

Files on `fix/57-get-all-pairs`:

- `PhTreeMultiMapSF2.java`: the API and the simple version (`findAllPairs()`)
- `v13/BoxPairGroupFinder.java` (new, still untracked): the combined version for boxes with up to 3 dimensions
- `util/BoxPairJoin.java` (new, still untracked): the combined version for 4 and more dimensions, any tree
- `v13/BoxPairFinder.java` (new, still untracked): the traversal
- `v13/PhIteratorBoxPairs.java` (new, still untracked): the iterator
- `TestMultiMapSolidF2.java`: `testGetAllPairs()`, 1D to 31D, compares with a check of all pairs
- `CHANGELOG.md`: the TODO is replaced with an entry for #57

## API

```java
// 'true': boxes that only touch each other also intersect
tree.getAllPairsCombined(true, (a, b) -> handleCollision(a, b));
tree.getAllPairsTraversal(true, (a, b) -> handleCollision(a, b));
tree.getAllPairsIterator(true, (a, b) -> handleCollision(a, b));
// Only pairs with at least one active value
tree.getAllPairs(x -> x.isMoving(), (a, b) -> handleCollision(a, b));
```

The first three have the same result. With 4 or more dimensions, traversal and iterator use the simple version, because
they only work with v13.

These choices were made by Claude and are not confirmed yet:

- Only `PhTreeMultiMapSF2` has it.
- Pairs must overlap. There is no maximum distance.
- "Active" is a predicate on the values. At least one value of a pair must be active. (That
  `getGeomActive()` means this is an assumption, the method does not exist in this repository.)
- Every pair is reported once, in undefined order. Values with identical boxes are also pairs.
- The callback must not change the tree.

## Basics: how boxes are stored

This is needed to understand the versions below.

A box with `d` dimensions is stored as a point with `2d` dimensions: first `lower`, then `upper`. Every node of the
tree divides each of the `2d` dimensions into two halves. The position of a child in its node (`hcPos`) has one bit
per dimension: 0 for the first half and 1 for the second half.

**Example with 1D boxes.** A node covers 0 to 16, so its middle is 8. `hcPos` has two bits, for `lower` and `upper`:

| Child (`hcPos`) | Boxes in it | Example |
|---|---|---|
| `00` | completely in the left half | [3, 5] |
| `01` | cross the middle | [6, 9] |
| `10` | impossible, because `lower` <= `upper` | |
| `11` | completely in the right half | [9, 12] |

**Inner and crossing children.** A child is *inner* if the bits for `lower` and `upper` are the same, here `00` and
`11`. All others are *crossing* children: their boxes cross the middle in at least one dimension. In 3D, there are 64
positions, 27 of them are possible: 8 inner and 19 crossing. With small boxes, most boxes are in inner children.

> Boxes in two different inner children can never intersect. There is at least one dimension where one box is in the
> left half and the other one is in the right half.

This is only true if `lower` and `upper` have the same prefix in the node. This is not the case inside of a crossing
child. For example, all boxes in child `01` start before 8 and end after 8, so they all intersect in this dimension.
Such nodes do not have any inner children.

**Two bit masks tell which children a box can intersect.** Box `b` intersects with another box if

- the other box starts before `b` ends: `other.lower <= b.upper`, and
- the other box ends after `b` starts: `other.upper >= b.lower`.

This is a window query with one limit per dimension. As for normal window queries, it is converted to two masks per
node, `minPos` and `maxPos`:

- The bit for `lower` can be 1 (second half) only if `b.upper` reaches the second half.
- The bit for `upper` can be 0 (first half) only if `b.lower` is in the first half.

A child can match only if `((hcPos | minPos) & maxPos) == hcPos`. In the example:

| Box | `minPos` | `maxPos` | Children that can match |
|---|---|---|---|
| [3, 5] | `00` | `01` | `00`, `01` |
| [6, 9] | `00` | `11` | `00`, `01`, `11` |
| [9, 12] | `01` | `11` | `01`, `11` |

If the box cannot reach the node at all, this is found at the same time and the whole node is skipped. (The root is
special, because its bits are the sign bits, so 1 means "smaller".)

**Visiting order.** Traversal, iterator and the combined version visit the children of a node in this order:

1. all crossing children, in z-order
2. all inner children, in z-order

In the example: `01`, then `00`, then `11`. In plain z-order it would be `00`, `01`, `11`.

Every pair has to be found from one of its two boxes. With the visiting order, this is always the box in the crossing
child. The boxes in inner children have nothing left to do in this node: all crossing children were already visited,
and they cannot intersect with the other inner children. Because most boxes are in inner children, this avoids most of
the work. In plain z-order, *every* box in `00` would have to look at `01`, although `01` contains only few boxes.

Nothing has to be sorted. The traversal goes through the children twice, first for the crossing and then for the inner
ones. The iterator goes through them once and writes both groups into one array, crossing children from the start and
inner children from the end.

## The versions

Version 2 exists only in the other branch. The timings in the sections 3 and 4 are from earlier runs.

### 1. Simple

One internal query per box with the stored keys, i.e. without conversion from/to `double`. Without the "active" filter,
the query skips all boxes that start earlier in the first dimension, because these pairs are found from the other box.
Works for all trees.

### 2. Temporary hierarchy

1. Copy the keys of all boxes in tree order into one large array. Neighbours in the array are usually close to each
   other, so there is no need to sort them.
2. Divide the array into groups of up to 8 boxes and calculate the bounding box of every group. Then combine two
   neighbours into a larger bounding box, and so on. The result is a binary tree of bounding boxes.
3. Compare the two halves with each other. If their bounding boxes do not intersect, skip them. Otherwise, continue
   with their halves, down to the groups. Do the same inside of each half.

It is fast because it compares whole groups with each other, the bounding boxes are as tight as possible, and all keys
are unpacked only once. Works for all trees, and can also use the "active" filter to skip groups.

### 3. v13 traversal (`BoxPairFinder`)

A single traversal of the tree, which remembers the boxes that are still needed ("candidates"). Every node on the path
from the root to the current node has its own list. A list of a node contains boxes that were already visited and that
may intersect with children of this node that are still to come. Each candidate consists of the key, the two masks for
this node, and the value.

**Creating candidates.** When the traversal reaches a box:

1. The box is compared with all candidates in the list of its own node: first the masks, then the coordinates. Every
   match is reported.
2. Then the box itself becomes a candidate. This is decided separately for every node on the path, up to the root:
   - If the current child of that node is an inner child, the box is not added, see "Visiting order". This is the case
     for most boxes and most nodes.
   - Otherwise, the masks for that node are calculated. The box is added if `maxPos` is larger than the position of
     the current child.

**Using candidates.** Boxes are only compared with the list of their own node. Therefore, a node needs all relevant
candidates from the nodes above it. When the traversal enters a sub-node, it goes through the list of the parent:

1. Candidates whose masks do not match the position of the sub-node are ignored.
2. For the others, the masks for the sub-node are calculated. This also checks the prefix of the sub-node. The
   candidate is ignored if it cannot reach the sub-node.
3. The rest is copied to the list of the sub-node, with the new masks.

So the lists become smaller on the way down, and only few candidates arrive at the bottom.

**Removing candidates.** There are two ways:

- When the traversal leaves a node, the whole list of this node is discarded. The candidates still exist in the lists
  of the nodes above, if they are needed there.
- While the inner children of a node are visited, their positions only increase. A candidate can be removed as soon as
  the current position reaches its `maxPos`, because it cannot match any later child. This is checked whenever the list
  is used. The candidate is replaced with the last one of the list, so nothing has to be moved. While the crossing
  children are visited, nothing is removed, because all inner children are still to come.

Example: [6, 9] in child `01` becomes a candidate with `maxPos` = `11`. It is compared with the boxes in `00`, and with
those in `11`, and is removed after that. [3, 5] in child `00` never becomes a candidate in this node.

**Why lists and not a second PH-tree?** The lists stay short because of the visiting order: with 100,000 3D boxes, the
longest list had 2,000 candidates with 0.1 overlaps per box, and 7,500 with 10 overlaps (measured with the combined
version, which uses the same lists for the larger nodes). Adding to a list and removing
from it is much cheaper than for a tree. Without the visiting order, the traversal needed up to 2.5 times as long and 3
to 220 times as much memory.

### 4. v13 iterator (`PhIteratorBoxPairs`)

Traverses the tree like an extent iterator. For every box, it goes from its node up to the root and executes a window
query on the children of each node that were not visited yet. All matches of a box are collected in a small array, and
`next()` returns them one by one.

**Every pair is found exactly once.** For two boxes there is one lowest node that contains both, in two different
children. When the iterator is at the box in the first child, the second child is still to come, so the query finds the
other box. When it is at the second box, the first child was already visited and is not queried again.

**Which levels can be skipped?** It is not possible to stop going up at some level: a large box that covers the
current one can be anywhere in the remaining tree, also below the root. But most levels can be skipped on the way up.
For every level there are these checks, the cheapest one first:

1. **Is the current child an inner child?** Then skip the level, see "Visiting order". This is one comparison of two
   numbers, because the crossing children are stored first (`index < nCrossing`). This check removes most levels.
2. **Can the box reach the node?** This is checked while calculating the masks for this node. If not, skip it.
3. **Do any of the remaining children match the masks?** This is one bit operation per remaining child. Only matching
   children are queried. If the child is a sub-node, its prefix and masks are checked again before it is opened.

Measured with 100,000 3D boxes, average per box:

| Overlaps per box | Levels up to the root | Left after check 1 | Sub-nodes opened | Entries looked at |
|---|---|---|---|---|
| 0.1 | 9.2 | 1.6 | 3.8 | 5.1 |
| 1 | 9.0 | 2.3 | 10.0 | 15.4 |
| 10 | 9.0 | 3.2 | 30.2 | 52.5 |

**Boxes that only touch.** To exclude them, the query window is made smaller by 1 on each side. The keys are `long`
values, so this is the smallest possible step, and `<=` becomes `<`. There is no additional cost.

**What did the optimizations bring?** (3D, 100,000 boxes, 1 overlap)

| | ms |
|---|---|
| Plain z-order | 141 |
| Children of the nodes on the path are unpacked only once | 141 |
| Additionally the visiting order | 97 |
| Additionally skip levels based on the region of the current child | no change, removed |

### 5. Combined version

This combines what worked best in the other versions. There are two variants, because no single one was the best for all
dimensions. `getAllPairsCombined()` chooses the variant.

#### Up to 3 dimensions: `BoxPairGroupFinder` (v13 only)

The tree divides the boxes into groups of up to 300 boxes. Inside of a group, unpacked boxes and tight bounding boxes are
used (version 2), which is much faster than reading the nodes of the tree. Between the groups, the visiting order and the
candidates (version 3) avoid most of the work.

For every node with more than 300 boxes:

1. Unpack all boxes in the *crossing* children, with everything below them. They form one group. Compare them with each
   other and with the candidates from the nodes above.
2. These boxes are now also candidates.
3. Go through the *inner* children:
   - Small children are unpacked into a group, until it has 300 boxes. The group is then compared with itself and with the
     candidates. After that, its boxes are not needed anymore.
   - For a child with more than 300 boxes, select those candidates that can intersect with the bounding box of the
     child. Then process the child in the same way (recursion). Remove the selected candidates afterwards.

To compare a group, a small hierarchy is built as in version 2. The hierarchy is compared with itself, and every candidate
is searched in the hierarchy.

This is simpler than version 3. The candidates need no masks and no lists per level, and are never removed one by one:
they are positions in one array, which is used as a stack. This is possible because all crossing boxes of a node are
handled at once, before any inner child.

#### 4 and more dimensions: `BoxPairJoin` (any tree)

With many dimensions, nearly all boxes cross the middle of a node in at least one dimension. So nearly all boxes become
candidates, and the tree does not help much. Bounding boxes are also less useful: they are large, and each of them
excludes only some boxes. This variant therefore copies all boxes into one group and *removes boxes in every step*:

1. **Compare a group with itself:** divide it into two halves, compare each half with itself, then both with each other.
2. **Compare two groups A and B:**
   - Remove all boxes from B that do not intersect with the bounding box of A.
   - Calculate the bounding box of the remaining boxes of B. Remove all boxes from A that do not intersect with it.
   - If few boxes remain (at most 1,000 comparisons), compare each with each other.
   - Otherwise, divide the larger group and compare both halves with the other group.

Every step uses another dimension, so each step removes boxes that the previous steps could not remove. Only positions
of boxes are copied, not the boxes.

A group is divided in the dimension in which the centers of the boxes are the furthest apart, so that both halves have the
same size. Only 16 boxes are used to find this dimension, which made it up to 1.5 times as fast (8D).

#### What was tried

| Idea | Result |
|---|---|
| Combined version with one structure per node instead of masks and lists (first prototype) | Same speed or faster, less code |
| Compare the candidates as a group instead of one by one | No gain, more code |
| Leaves with 4 or 16 instead of 8 boxes, groups with 100 or 1,000 instead of 300 | No clear gain |
| Divide the groups by position instead of using the order in the tree (hierarchy) | Up to 2 times slower in 2D/3D, faster from 8D |
| Remove boxes in every step, also in 2D/3D | 1.3 to 1.5 times slower for most cases in 2D/3D, 2 to 3 times faster in 8D/12D |
| Candidates as positions instead of copied boxes | Same speed, a quarter of the memory (3D) |
| Blocks of consecutive boxes and one normal window query per block, for any tree | 2 to 4 times slower |

## Results

Best time in ms, random boxes with IEEE preprocessor, JDK 17. "Overlaps" is roughly the number of intersecting boxes per
box. "Clustered" means 50 clusters. All with the methods in the API and at most two benchmarks at the same time. The times
vary by 10 to 30% between runs, so small differences do not mean anything.

| Up to 3D | One query per box | Combined | Traversal | Iterator |
|---|---|---|---|---|
| 2D, 10,000, 1 overlap | 15.9 | **1.8** | 2.7 | 2.5 |
| 2D, 100,000, 0.01 overlaps | 122 | **12** | 14 | 12 |
| 2D, 100,000, 0.1 overlaps | 201 | **14** | 20 | 19 |
| 2D, 100,000, 1 overlap | 264 | **20** | 37 | 35 |
| 2D, 100,000, 10 overlaps | 537 | **39** | 69 | 79 |
| 2D, 100,000, clustered | 162 | **14** | 15 | 14 |
| 2D, 100,000, 0.1% of boxes 20x larger | 278 | **20** | 36 | 33 |
| 2D, 500,000, 1 overlap | 2179 | **125** | 227 | 178 |
| 3D, 10,000, 1 overlap | 33.8 | **3.7** | 5.7 | 5.8 |
| 3D, 100,000, 0.01 overlaps | 221 | **18** | 27 | 19 |
| 3D, 100,000, 0.1 overlaps | 311 | **26** | 40 | 36 |
| 3D, 100,000, 1 overlap | 511 | **47** | 74 | 74 |
| 3D, 100,000, 10 overlaps | 1051 | **101** | 176 | 188 |
| 3D, 100,000, clustered | 247 | **22** | 30 | 30 |
| 3D, 100,000, 0.1% of boxes 20x larger | 575 | **46** | 79 | 83 |
| 3D, 500,000, 1 overlap | 4966 | **283** | 427 | 499 |

| 4D and more | One query per box | Combined | Simple (= traversal and iterator method) | Iterator, if v13 is forced |
|---|---|---|---|---|
| 4D, 20,000 | 157 | **12** | 73 | 29 |
| 5D, 20,000 | 283 | **18** | 130 | 59 |
| 6D, 20,000 | 452 | **27** | 209 | 109 |
| 8D, 20,000 | 605 | **44** | 400 | 236 |
| 10D, 20,000 | 522 | **72** | 462 | 260 |
| 12D, 20,000 | 503 | **121** | 401 | 281 |
| 16D, 20,000 | 416 | **259** | 457 | 278 |
| 4D, 100,000 | 1167 | **79** | 596 | 173 |
| 6D, 100,000 | 3836 | **275** | 2023 | 844 |

- **The advantage becomes smaller with more dimensions:** 13 to 17 times as fast as one query per box up to 6D, 4 times in
  12D, 1.6 times in 16D. The boxes in this test have to be large to intersect at all in many dimensions, for example about
  half of the whole range per dimension in 16D. No index can exclude many boxes then.
- **Comparison with the full hierarchy (version 2), earlier run:** the combined version is as fast or faster in 2D/3D, and
  clearly faster with many dimensions, for example 8D 83 ms and 12D 362 ms for the hierarchy.
- **"Active" filter** with 5% active values, simple version: about as fast as querying only the active boxes, up to 25%
  faster for large trees. It becomes slow if most values are active.

### Memory

Memory that is allocated during one call, in kB and relative to the memory of the tree (1 overlap per box):

| Boxes | Tree | Combined | Traversal | Iterator |
|---|---|---|---|---|
| 2D, 100,000 | 7,886 | 227 (3%) | 425 (5%) | 11 (0.1%) |
| 2D, 500,000 | 38,742 | 538 (1%) | 960 (2%) | 12 (0.03%) |
| 3D, 10,000 | 914 | 261 (29%) | 465 (51%) | 29 (3%) |
| 3D, 100,000 | 8,340 | 1,176 (14%) | 2,228 (27%) | 45 (0.5%) |
| 3D, 500,000 | 40,528 | 4,770 (12%) | 7,250 (18%) | 61 (0.2%) |
| 4D, 20,000 | 4,013 | 1,485 (37%) | 2 (0.05%) | 2 (0.05%) |
| 4D, 100,000 | 19,874 | 7,423 (37%) | 2 (0.01%) | 2 (0.01%) |
| 5D, 20,000 | 4,260 | 1,798 (42%) | 2 (0.05%) | 2 (0.05%) |

- This is the sum of everything that is allocated during a call. The memory in use at any time is lower, because the arrays
  are replaced with larger ones when they are full.
- One query per box and the simple version need 2 to 3 kB, the full hierarchy about 80% of the tree (3D).
- "Tree" is the measured heap memory of the tree without the values. It does **not** include the array pools of the tree,
  see below. If they are included, the percentages are lower, e.g. 7% instead of 14% for the combined version with
  100,000 3D boxes.

**Found along the way** (not caused by `getAllPairs()`, already in 2.8.2):

- Every v13 tree allocates about 8.3 MB for its array pools, every v16 tree about 16.6 MB, even with a single entry. The
  reason is that `LongArrayPool` and `ObjectArrayPool` create arrays for 10,000 different sizes with 100 slots each in
  the constructor. Creating them when they are needed would avoid this. This matters for applications with many trees.
- `getStats().getCalculatedMemSize()` is correct for v13, but much too low for v16: 283 kB instead of about 4,000 kB for
  20,000 4D boxes.

### Checks

- 8,742 random trees (1D to 8D, v13 and v16, up to 2,500 boxes) compared with a check of all pairs, for all three
  methods, with and without touching boxes: no errors.
- The repository test notices all of 15 deliberate mistakes in the new classes.
- The full test suite passes (1125 tests, 4 skipped).

## Open decisions

1. **Which versions should stay?** All three are in the API for now.
   - Proposal: keep the combined version as `getAllPairs(includeTouching, callback)`, because it was the fastest in all
     tests.
   - Keep the iterator class, for low memory or if somebody wants to pause. The API could return the iterator instead of
     using a callback, otherwise pausing is not possible.
   - Remove the traversal. It has no advantage over the other two.
2. **"Active" filter:** add it to the combined version, for the case that many values are active? The queries should stay
   for few active values.
3. **Port the iterator to v16?** Only useful if low memory is important with 4 or more dimensions.
4. Confirm the choices in the section "API".
5. Idea, not tried: several threads. In `BoxPairJoin`, the two halves of a group can be compared independently. In
   `BoxPairGroupFinder`, this is possible for inner children. The callback would be called from several threads.

## To finish

1. Decide on the points above.
2. Run the full test suite again if anything changed.
3. Delete the versions that are not used.
4. Commit (including the new files in `v13` and `util`), push and create the pull request; check that it gets #57.
5. Delete the branch that is not used, and this file.
