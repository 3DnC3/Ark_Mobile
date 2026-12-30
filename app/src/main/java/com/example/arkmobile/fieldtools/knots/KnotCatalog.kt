package com.example.arkmobile.fieldtools.knots

/** Original line drawings. Coordinates are 0..1 across the figure. */
data class Strand(val over: Boolean, val pts: List<Pair<Float, Float>>, val isWorkingEnd: Boolean = false)

data class Post(val x: Float, val y: Float, val w: Float, val h: Float)

data class KnotArt(val post: Post?, val strands: List<Strand>, val caption: String = "")

data class Knot(
    val id: String,
    val name: String,
    val altNames: String,
    val uses: String,
    val strengths: String,
    val limits: String,
    val dressing: String,
    val inspection: String,
    val untying: String,
    val steps: List<String>,
    val stepArts: List<KnotArt>,
    val art: KnotArt,
    val extraCaution: String? = null,
)

private fun strand(over: Boolean, isWorkingEnd: Boolean = false, vararg xy: Float): Strand {
    require(xy.size % 2 == 0)
    return Strand(over, xy.toList().chunked(2).map { it[0] to it[1] }, isWorkingEnd)
}

object KnotCatalog {
    const val BANNER =
        "Detailed step-by-step visual knot instructions. Utility knots for camp, boats, loads, and general outdoor work. Do not use them for climbing, rescue, or fall arrest."

    val knots: List<Knot> = listOf(
        Knot(
            id = "bowline",
            name = "Bowline",
            altNames = "The King of Knots",
            uses = "A fixed loop in the end of a rope: around a ring, a post, a pack, or a boat fitting.",
            strengths = "The loop does not cinch closed under a steady pull, and the knot is usually easy to untie afterward.",
            limits = "It can work loose if the load cycles on and off, or if the rope is stiff or slippery. Leave a tail several inches long. Not a harness tie-in.",
            dressing = "Ensure the collar wraps correctly around the standing part with the working end exiting inside the loop.",
            inspection = "Check that the loop is fixed, the collar is secure, and a 3-6 inch tail remains.",
            untying = "Push the bight of the collar back through the loop to break the nip.",
            steps = listOf(
                "Form a small loop ('rabbit hole') in the standing part, with the working end lying over.",
                "Pass the working end ('rabbit') up through that loop from underneath.",
                "Take the working end around behind the standing part ('around the tree').",
                "Pass it back down through the small loop ('back down the rabbit hole').",
                "Dress it so the tail sits inside the big loop, then pull the standing part to tighten.",
            ),
            stepArts = listOf(
                KnotArt(null, listOf(strand(false, true, 0.18f, 0.08f, 0.18f, 0.42f), strand(false, false, 0.18f, 0.30f, 0.38f, 0.30f)), "Step 1: Form standing bight"),
                KnotArt(null, listOf(strand(false, true, 0.18f, 0.42f, 0.34f, 0.62f), strand(false, false, 0.18f, 0.08f, 0.18f, 0.42f)), "Step 2: Up through the eye"),
                KnotArt(null, listOf(strand(false, true, 0.34f, 0.62f, 0.22f, 0.72f, 0.52f, 0.72f)), "Step 3: Around standing part"),
                KnotArt(null, listOf(strand(false, true, 0.52f, 0.72f, 0.18f, 0.42f)), "Step 4: Back down through eye"),
                KnotArt(null, listOf(strand(false, false, 0.18f, 0.08f, 0.18f, 0.42f, 0.34f, 0.62f, 0.22f, 0.72f), strand(true, false, 0.22f, 0.72f, 0.42f, 0.48f, 0.62f, 0.62f, 0.78f, 0.42f)), "Step 5: Completed Bowline"),
            ),
            art = KnotArt(
                post = null,
                strands = listOf(
                    strand(false, false, 0.18f, 0.08f, 0.18f, 0.42f, 0.34f, 0.62f, 0.22f, 0.72f),
                    strand(true, false, 0.22f, 0.72f, 0.42f, 0.48f, 0.62f, 0.62f, 0.78f, 0.42f, 0.86f, 0.22f, 0.70f, 0.22f, 0.48f, 0.38f, 0.36f, 0.28f),
                ),
            ),
        ),
        Knot(
            id = "clove",
            name = "Clove hitch",
            altNames = "Builder's Hitch",
            uses = "A quick hold to a post, rail, tree, or bar. Also a start for lashings.",
            strengths = "Fast to tie and release. It holds while the standing part stays under a steady pull against the wraps.",
            limits = "It slips if the load goes slack or the post is smooth. Add a half hitch on the standing part if needed.",
            dressing = "Ensure turns lie tightly against the post with the crossing strand binding both turns.",
            inspection = "Check that both turns are snug against the anchor post and the locking cross is secure.",
            untying = "Lift the working end off the post; the hitch instantly collapses.",
            steps = listOf(
                "Take a turn around the post with the working end.",
                "Cross the working end over the standing part to form a locking turn.",
                "Take a second turn around the post and tuck the working end under that cross.",
                "Pull both ends so the two turns sit snug against the post.",
            ),
            stepArts = listOf(
                KnotArt(Post(0.46f, 0.08f, 0.08f, 0.84f), listOf(strand(false, true, 0.02f, 0.58f, 0.46f, 0.58f)), "Step 1: First turn around post"),
                KnotArt(Post(0.46f, 0.08f, 0.08f, 0.84f), listOf(strand(false, true, 0.46f, 0.58f, 0.62f, 0.42f)), "Step 2: Cross over standing part"),
                KnotArt(Post(0.46f, 0.08f, 0.08f, 0.84f), listOf(strand(false, true, 0.62f, 0.42f, 0.62f, 0.72f, 0.40f, 0.72f)), "Step 3: Second turn and tuck"),
                KnotArt(Post(0.46f, 0.08f, 0.08f, 0.84f), listOf(strand(false, false, 0.02f, 0.58f, 0.46f, 0.58f), strand(true, false, 0.40f, 0.72f, 0.40f, 0.36f, 0.66f, 0.48f, 0.98f, 0.48f)), "Step 4: Completed Clove Hitch"),
            ),
            art = KnotArt(
                post = Post(0.46f, 0.08f, 0.08f, 0.84f),
                strands = listOf(
                    strand(false, false, 0.02f, 0.58f, 0.46f, 0.58f, 0.62f, 0.42f, 0.62f, 0.72f, 0.40f, 0.72f),
                    strand(true, false, 0.40f, 0.72f, 0.40f, 0.36f, 0.66f, 0.48f, 0.98f, 0.48f),
                ),
            ),
        ),
        Knot(
            id = "square",
            name = "Square knot",
            altNames = "Reef Knot",
            uses = "Binding a bundle, tying a bandage, or joining two ends of the same rope around an object.",
            strengths = "Lies flat and is easy to untie when used as a binding knot.",
            limits = "Do not use to join two ropes that will be pulled apart under heavy load; it can capsize and slip.",
            dressing = "Ensure both overhand components lock flat without crossing wrongly into a granny knot.",
            inspection = "Check that free ends exit alongside their respective standing parts on the same side.",
            untying = "Push the outer loops toward each other to collapse the knot.",
            steps = listOf(
                "Cross the right end over the left and tuck under. Pull snug.",
                "Cross the end now on the left over the right and tuck under.",
                "Pull the two standing parts to seat the knot flat.",
            ),
            stepArts = listOf(
                KnotArt(null, listOf(strand(false, true, 0.04f, 0.62f, 0.32f, 0.62f, 0.32f, 0.38f)), "Step 1: Right over left and tuck"),
                KnotArt(null, listOf(strand(false, true, 0.96f, 0.40f, 0.68f, 0.40f, 0.68f, 0.74f)), "Step 2: Left over right and tuck"),
                KnotArt(null, listOf(strand(false, false, 0.04f, 0.62f, 0.32f, 0.62f, 0.32f, 0.38f, 0.55f, 0.38f, 0.55f, 0.70f, 0.28f, 0.70f), strand(true, false, 0.96f, 0.40f, 0.68f, 0.40f, 0.68f, 0.74f, 0.42f, 0.74f, 0.42f, 0.28f, 0.72f, 0.28f)), "Step 3: Completed Square Knot"),
            ),
            art = KnotArt(
                post = null,
                strands = listOf(
                    strand(false, false, 0.04f, 0.62f, 0.32f, 0.62f, 0.32f, 0.38f, 0.55f, 0.38f, 0.55f, 0.70f, 0.28f, 0.70f),
                    strand(true, false, 0.96f, 0.40f, 0.68f, 0.40f, 0.68f, 0.74f, 0.42f, 0.74f, 0.42f, 0.28f, 0.72f, 0.28f),
                ),
            ),
        ),
        Knot(
            id = "tautline",
            name = "Taut-line hitch",
            altNames = "Midshipman's Hitch",
            uses = "A guy line, tent line, or clothesline loop that needs to be tightened and later adjusted.",
            strengths = "Slideable when holding wraps, grips securely when line is loaded.",
            limits = "Holds only while line stays tight. Check after wind or rain.",
            dressing = "Neatly wind the internal turns inside the loop without overlapping.",
            inspection = "Verify two turns inside the loop and one locking turn outside.",
            untying = "Push the hitch toward the anchor to slacken, then unwind.",
            steps = listOf(
                "Pass working end around anchor and back alongside standing part.",
                "Inside the loop, take two turns wrapping back toward the anchor.",
                "Outside the loop, take one locking turn and tuck under.",
                "Slide to set length and load line.",
            ),
            stepArts = listOf(
                KnotArt(Post(0.08f, 0.30f, 0.10f, 0.28f), listOf(strand(false, true, 0.18f, 0.42f, 0.78f, 0.42f)), "Step 1: Around anchor line"),
                KnotArt(Post(0.08f, 0.30f, 0.10f, 0.28f), listOf(strand(false, true, 0.78f, 0.42f, 0.40f, 0.62f)), "Step 2: Two internal wraps"),
                KnotArt(Post(0.08f, 0.30f, 0.10f, 0.28f), listOf(strand(false, true, 0.40f, 0.62f, 0.30f, 0.78f)), "Step 3: External locking turn"),
                KnotArt(Post(0.08f, 0.30f, 0.10f, 0.28f), listOf(strand(false, false, 0.18f, 0.42f, 0.78f, 0.42f, 0.78f, 0.62f, 0.40f, 0.62f), strand(true, false, 0.40f, 0.62f, 0.40f, 0.28f, 0.62f, 0.28f, 0.62f, 0.78f, 0.30f, 0.78f)), "Step 4: Completed Taut-Line"),
            ),
            art = KnotArt(
                post = Post(0.08f, 0.30f, 0.10f, 0.28f),
                strands = listOf(
                    strand(false, false, 0.18f, 0.42f, 0.78f, 0.42f, 0.78f, 0.62f, 0.40f, 0.62f),
                    strand(true, false, 0.40f, 0.62f, 0.40f, 0.28f, 0.62f, 0.28f, 0.62f, 0.78f, 0.30f, 0.78f),
                ),
            ),
        ),
        Knot(
            id = "trucker",
            name = "Trucker's hitch",
            altNames = "Lorry Knot",
            uses = "Cinching a load on a rack, pulling a tarp tight, or hauling line with mechanical advantage.",
            strengths = "Acts like a crude pulley to pull line extra tight. Easy release with a slipped loop.",
            limits = "Loop is not a rated pulley. Keep fingers clear of pinch points.",
            dressing = "Ensure the loop is clean and half hitches lock securely below it.",
            inspection = "Check that tension is held by the locking half hitches, not just hand grip.",
            untying = "Pull the slip tail to instantly release the tension loop.",
            steps = listOf(
                "Make a slipped loop in the line a few feet from the anchor.",
                "Pass working end around the far anchor.",
                "Bring back through the loop and haul down to tighten.",
                "Finish with two half hitches on the standing part.",
            ),
            stepArts = listOf(
                KnotArt(null, listOf(strand(false, true, 0.08f, 0.20f, 0.40f, 0.20f)), "Step 1: Tie loop in line"),
                KnotArt(null, listOf(strand(false, true, 0.40f, 0.20f, 0.55f, 0.38f)), "Step 2: Around anchor and back"),
                KnotArt(null, listOf(strand(false, true, 0.55f, 0.38f, 0.40f, 0.52f)), "Step 3: Through loop for mechanical advantage"),
                KnotArt(null, listOf(strand(false, false, 0.08f, 0.20f, 0.40f, 0.20f, 0.55f, 0.38f, 0.40f, 0.52f, 0.28f, 0.36f), strand(true, false, 0.55f, 0.38f, 0.86f, 0.38f, 0.86f, 0.70f, 0.48f, 0.78f, 0.48f, 0.92f)), "Step 4: Completed Trucker's Hitch"),
            ),
            art = KnotArt(
                post = null,
                strands = listOf(
                    strand(false, false, 0.08f, 0.20f, 0.40f, 0.20f, 0.55f, 0.38f, 0.40f, 0.52f, 0.28f, 0.36f),
                    strand(true, false, 0.55f, 0.38f, 0.86f, 0.38f, 0.86f, 0.70f, 0.48f, 0.78f, 0.48f, 0.92f),
                ),
            ),
        ),
        Knot(
            id = "sheet",
            name = "Sheet bend",
            altNames = "Becket Bend",
            uses = "Joining two ropes, especially of different thicknesses (put bight in thicker rope).",
            strengths = "More secure than a square knot for joining two lines. Short ends finish on same side.",
            limits = "Slippery ropes can slip. Use double sheet bend for extra security.",
            dressing = "Ensure thinner rope wraps securely around both legs of the thicker rope bight.",
            inspection = "Check that both tails exit on the same side and are at least 4 inches long.",
            untying = "Push the bend together to loosen the nip and unweave.",
            steps = listOf(
                "Make a bight in the thicker rope.",
                "Pass the thinner rope up through the bight.",
                "Take it around behind both legs of the bight.",
                "Tuck under itself and pull both standing parts.",
            ),
            stepArts = listOf(
                KnotArt(null, listOf(strand(false, true, 0.08f, 0.30f, 0.40f, 0.30f)), "Step 1: Bight in thicker rope"),
                KnotArt(null, listOf(strand(false, true, 0.92f, 0.55f, 0.40f, 0.55f)), "Step 2: Thinner rope up through bight"),
                KnotArt(null, listOf(strand(false, true, 0.40f, 0.55f, 0.28f, 0.40f, 0.28f, 0.62f)), "Step 3: Around behind bight legs"),
                KnotArt(null, listOf(strand(false, false, 0.08f, 0.30f, 0.40f, 0.30f, 0.40f, 0.70f, 0.08f, 0.70f), strand(true, false, 0.92f, 0.55f, 0.48f, 0.55f, 0.28f, 0.40f, 0.28f, 0.62f, 0.55f, 0.62f, 0.70f, 0.78f)), "Step 4: Completed Sheet Bend"),
            ),
            art = KnotArt(
                post = null,
                strands = listOf(
                    strand(false, false, 0.08f, 0.30f, 0.40f, 0.30f, 0.40f, 0.70f, 0.08f, 0.70f),
                    strand(true, false, 0.92f, 0.55f, 0.48f, 0.55f, 0.28f, 0.40f, 0.28f, 0.62f, 0.55f, 0.62f, 0.70f, 0.78f),
                ),
            ),
        ),
        Knot(
            id = "figure8",
            name = "Figure eight",
            altNames = "Figure Eight Stopper",
            uses = "A stopper knot so a rope cannot run through a pulley, grommet, or hole.",
            strengths = "Bulky, easy to inspect visually, and usually easy to untie after load.",
            limits = "Stopper knot only. Not a climbing harness tie-in.",
            dressing = "Form a clean 8-shape before seating tightly.",
            inspection = "Check that the figure-8 shape is symmetrical with a clean tail.",
            untying = "Push the top loop backward to loosen the turns.",
            steps = listOf(
                "Make a loop near the end of the rope.",
                "Pass working end behind standing part.",
                "Pass working end forward through the first loop.",
                "Pull to form flat figure eight.",
            ),
            stepArts = listOf(
                KnotArt(null, listOf(strand(false, true, 0.22f, 0.88f, 0.22f, 0.48f)), "Step 1: Form initial loop"),
                KnotArt(null, listOf(strand(false, true, 0.22f, 0.48f, 0.42f, 0.22f)), "Step 2: Around behind standing part"),
                KnotArt(null, listOf(strand(false, true, 0.42f, 0.22f, 0.68f, 0.40f)), "Step 3: Forward through loop"),
                KnotArt(null, listOf(strand(false, false, 0.22f, 0.88f, 0.22f, 0.48f, 0.42f, 0.22f, 0.68f, 0.40f, 0.55f, 0.62f), strand(true, false, 0.55f, 0.62f, 0.32f, 0.48f, 0.48f, 0.28f, 0.74f, 0.52f, 0.74f, 0.88f)), "Step 4: Completed Figure Eight"),
            ),
            art = KnotArt(
                post = null,
                strands = listOf(
                    strand(false, false, 0.22f, 0.88f, 0.22f, 0.48f, 0.42f, 0.22f, 0.68f, 0.40f, 0.55f, 0.62f),
                    strand(true, false, 0.55f, 0.62f, 0.32f, 0.48f, 0.48f, 0.28f, 0.74f, 0.52f, 0.74f, 0.88f),
                ),
            ),
            extraCaution = "Not a climbing tie-in. Harness follow-through is a different knot.",
        ),
        Knot(
            id = "timber",
            name = "Timber hitch",
            altNames = "Bowman's Knot",
            uses = "Dragging a log or pole, or starting a lashing, when pull stays in one direction.",
            strengths = "Tightens as you pull and collapses instantly when pull stops for easy removal.",
            limits = "Holds only in direction of pull. Add half hitch near front for stability.",
            dressing = "Ensure at least 3 tight wraps follow the lay of the rope around the log.",
            inspection = "Check that wraps bite securely into the log surface under tension.",
            untying = "Release pull and slide wraps off the log.",
            steps = listOf(
                "Pass working end around log.",
                "Bring around standing part.",
                "Tuck back around itself at least 3 times following rope lay.",
                "Push wraps snug against log and pull standing part.",
            ),
            stepArts = listOf(
                KnotArt(Post(0.18f, 0.38f, 0.64f, 0.22f), listOf(strand(false, true, 0.50f, 0.08f, 0.18f, 0.50f)), "Step 1: Around log"),
                KnotArt(Post(0.18f, 0.38f, 0.64f, 0.22f), listOf(strand(false, true, 0.18f, 0.50f, 0.18f, 0.60f)), "Step 2: Around standing part"),
                KnotArt(Post(0.18f, 0.38f, 0.64f, 0.22f), listOf(strand(false, true, 0.18f, 0.60f, 0.82f, 0.60f)), "Step 3: Three wraps around bight"),
                KnotArt(Post(0.18f, 0.38f, 0.64f, 0.22f), listOf(strand(false, false, 0.50f, 0.08f, 0.50f, 0.38f, 0.18f, 0.50f, 0.18f, 0.60f, 0.82f, 0.60f), strand(true, false, 0.82f, 0.60f, 0.62f, 0.78f, 0.40f, 0.70f, 0.55f, 0.86f)), "Step 4: Completed Timber Hitch"),
            ),
            art = KnotArt(
                post = Post(0.18f, 0.38f, 0.64f, 0.22f),
                strands = listOf(
                    strand(false, false, 0.50f, 0.08f, 0.50f, 0.38f, 0.18f, 0.50f, 0.18f, 0.60f, 0.82f, 0.60f),
                    strand(true, false, 0.82f, 0.60f, 0.62f, 0.78f, 0.40f, 0.70f, 0.55f, 0.86f),
                ),
            ),
        ),
        Knot(
            id = "prusik",
            name = "Prusik knot",
            altNames = "Slide-and-Grip Hitch",
            uses = "A slide-and-grip hitch: smaller cord around larger rope, used to ascend or hold tension.",
            strengths = "Slides when loose, grips securely when loaded.",
            limits = "Grip depends on cord diameter, wraps, and dry rope. Can slip on wet/icy rope.",
            dressing = "Ensure wraps lie neatly side by side without crossing over each other.",
            inspection = "Check that all wraps are uniform and test grip with light load before trusting.",
            untying = "Push wraps together to relieve friction, then slide off.",
            steps = listOf(
                "Use closed loop of cord smaller than main rope.",
                "Pass loop around main rope and back through itself.",
                "Wrap a second time and pass through itself again.",
                "Dress wraps side by side and test grip.",
            ),
            stepArts = listOf(
                KnotArt(Post(0.46f, 0.06f, 0.08f, 0.88f), listOf(strand(false, true, 0.20f, 0.72f, 0.46f, 0.72f)), "Step 1: Closed cord loop"),
                KnotArt(Post(0.46f, 0.06f, 0.08f, 0.88f), listOf(strand(false, true, 0.46f, 0.72f, 0.68f, 0.58f)), "Step 2: First wrap through eye"),
                KnotArt(Post(0.46f, 0.06f, 0.08f, 0.88f), listOf(strand(false, true, 0.68f, 0.58f, 0.68f, 0.42f, 0.30f, 0.42f)), "Step 3: Second wrap and dress"),
                KnotArt(Post(0.46f, 0.06f, 0.08f, 0.88f), listOf(strand(false, false, 0.20f, 0.72f, 0.46f, 0.72f, 0.68f, 0.58f, 0.68f, 0.42f, 0.30f, 0.42f), strand(true, false, 0.30f, 0.42f, 0.30f, 0.28f, 0.70f, 0.28f, 0.70f, 0.62f, 0.22f, 0.62f)), "Step 4: Completed Prusik"),
            ),
            art = KnotArt(
                post = Post(0.46f, 0.06f, 0.08f, 0.88f),
                strands = listOf(
                    strand(false, false, 0.20f, 0.72f, 0.46f, 0.72f, 0.68f, 0.58f, 0.68f, 0.42f, 0.30f, 0.42f),
                    strand(true, false, 0.30f, 0.42f, 0.30f, 0.28f, 0.70f, 0.28f, 0.70f, 0.62f, 0.22f, 0.62f),
                ),
            ),
            extraCaution = "Prusik is used in climbing/rescue only with professional training and proper gear.",
        ),
        Knot(
            id = "half",
            name = "Two half hitches",
            altNames = "Anchor Bend Component",
            uses = "Tying a rope to a post, ring, rail, or eye when pull is steady.",
            strengths = "Simple, reliable, and easy to untie.",
            limits = "Can slip on smooth synthetic rope. Add extra turns if needed.",
            dressing = "Ensure both half hitches are tied in the same direction and pulled tight.",
            inspection = "Check that two clean half hitches lock securely around standing part.",
            untying = "Capsize the second half hitch, then slide off.",
            steps = listOf(
                "Pass working end around post or through ring.",
                "Tie a half hitch on the standing part.",
                "Tie a second half hitch the same way closer to the end.",
                "Push hitches together and pull standing part.",
            ),
            stepArts = listOf(
                KnotArt(Post(0.10f, 0.18f, 0.12f, 0.64f), listOf(strand(false, true, 0.22f, 0.40f, 0.55f, 0.40f)), "Step 1: Around post"),
                KnotArt(Post(0.10f, 0.18f, 0.12f, 0.64f), listOf(strand(false, true, 0.55f, 0.40f, 0.70f, 0.55f)), "Step 2: First half hitch"),
                KnotArt(Post(0.10f, 0.18f, 0.12f, 0.64f), listOf(strand(false, true, 0.70f, 0.55f, 0.55f, 0.70f)), "Step 3: Second half hitch"),
                KnotArt(Post(0.10f, 0.18f, 0.12f, 0.64f), listOf(strand(false, false, 0.22f, 0.40f, 0.55f, 0.40f, 0.70f, 0.55f, 0.55f, 0.70f), strand(true, false, 0.55f, 0.70f, 0.40f, 0.58f, 0.40f, 0.82f, 0.62f, 0.82f, 0.78f, 0.66f)), "Step 4: Completed Two Half Hitches"),
            ),
            art = KnotArt(
                post = Post(0.10f, 0.18f, 0.12f, 0.64f),
                strands = listOf(
                    strand(false, false, 0.22f, 0.40f, 0.55f, 0.40f, 0.70f, 0.55f, 0.55f, 0.70f),
                    strand(true, false, 0.55f, 0.70f, 0.40f, 0.58f, 0.40f, 0.82f, 0.62f, 0.82f, 0.78f, 0.66f),
                ),
            ),
        ),
    )

    fun byId(id: String): Knot? = knots.find { it.id == id }
}
