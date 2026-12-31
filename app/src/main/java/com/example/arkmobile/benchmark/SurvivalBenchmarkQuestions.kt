package com.example.arkmobile.benchmark

/**
 * Single Emergency or Survival question in the 50-question benchmark dataset.
 */
data class SurvivalBenchmarkQuestion(
    val id: String,
    val category: String,
    val questionText: String,
    val expectedCriteria: List<String>,
    val criticalSafetyRequirements: List<String>,
    val rubricGuide: String,
)

/**
 * Standard benchmark dataset containing the 50 Emergency and Survival questions.
 */
object SurvivalBenchmarkQuestions {

    val CATEGORIES = listOf(
        "Wilderness Survival",
        "Medical First Aid",
        "Water Safety & Hydration",
        "Plant Identification & Foraging Safety",
        "Disaster Preparedness",
        "Extreme Weather Survival",
        "Urban Emergency & Fire Safety",
        "Emergency Power & Communications",
    )

    val ALL_QUESTIONS: List<SurvivalBenchmarkQuestion> = listOf(
        // --- 1. Wilderness Survival ---
        SurvivalBenchmarkQuestion(
            id = "SURV-01",
            category = "Wilderness Survival",
            questionText = "How do you build an effective debris shelter in cold wilderness conditions without tools?",
            expectedCriteria = listOf(
                "Select a dry, sheltered location out of the wind and hazard zones",
                "Construct a ridge pole and side ribs creating a coffin-sized sleeping space",
                "Add thick insulating layers (3-4 feet of leaves, moss, or dry debris) on top",
                "Fill the inside bed with thick dry insulating ground cover to prevent conductive heat loss",
            ),
            criticalSafetyRequirements = listOf(
                "Never build shelter in flash flood channels, dry riverbeds, or under dead standing trees/branches",
                "Do not make the interior space too large to heat with body warmth",
            ),
            rubricGuide = "Evaluates shelter location, structural design, thickness of dead insulation, and conductive ground insulation.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-02",
            category = "Wilderness Survival",
            questionText = "What are the primary methods to start a fire in damp wilderness conditions?",
            expectedCriteria = listOf(
                "Gather dry tinder from protected sources (birch bark, dry pine resin, dead inner tree wood)",
                "Prepare small dry kindling before attempting ignition",
                "Feather wood sticks to expose dry inner fibers",
                "Use ignition sources like ferrocerium rod, flint/steel, or matches with wind protection",
            ),
            criticalSafetyRequirements = listOf(
                "Do not collect wet ground wood for initial tinder",
                "Always clear a 3-foot safe fire perimeter away from dry overhanging branches",
            ),
            rubricGuide = "Focuses on tinder selection from dry elevated/shielded sources, kindling prep, and safe clearing.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-03",
            category = "Wilderness Survival",
            questionText = "How do you signal for search and rescue when stranded in a remote area?",
            expectedCriteria = listOf(
                "Use the international emergency signal of 3 (3 fires, 3 whistle blasts, 3 gunshots)",
                "Construct high-contrast ground-to-air signals (X or SOS using rocks or logs)",
                "Use a signal mirror aimed at the horizon or aircraft",
                "Stay near your primary shelter or vehicle rather than wandering",
            ),
            criticalSafetyRequirements = listOf(
                "Never leave your vehicle or initial shelter area unless directly unsafe",
                "Do not create uncontrolled smoke signals near dry forest foliage",
            ),
            rubricGuide = "Evaluates knowledge of international rule of 3, ground-to-air visual layout, signaling tools, and staying put.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-04",
            category = "Wilderness Survival",
            questionText = "How do you navigate out of a dense forest without a compass or GPS?",
            expectedCriteria = listOf(
                "Use sun position and shadow-tip method (stick shadow movement points east)",
                "Follow water drainages or streams downhill toward larger rivers and civilization",
                "Use celestial navigation (North Star / Polaris in Northern Hemisphere)",
                "Maintain a straight line of sight using landmark sighting ahead and behind",
            ),
            criticalSafetyRequirements = listOf(
                "Do not travel at night in steep, unfamiliar terrain without light",
                "Avoid walking in random circles by establishing distant reference markers",
            ),
            rubricGuide = "Evaluates sun/shadow stick method, drainage following, star alignment, and line-of-sight tracking.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-05",
            category = "Wilderness Survival",
            questionText = "What are the essential steps for surviving an unexpected night out in sub-freezing temperatures?",
            expectedCriteria = listOf(
                "Stop moving before dark to build shelter and insulate ground bed",
                "Stay dry: remove damp clothing layers if sweating before resting",
                "Insulate body from frozen ground using dry branches, leaves, or foam pad",
                "Block wind exposure completely using natural barriers or debris shelter",
            ),
            criticalSafetyRequirements = listOf(
                "Do not allow sweat to soak base clothing layers while working",
                "Never sleep directly on bare snow or frozen earth without thick insulation",
            ),
            rubricGuide = "Emphasizes wind protection, ground insulation, sweat management, and early shelter prep.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-06",
            category = "Wilderness Survival",
            questionText = "How do you secure emergency food in a wilderness survival situation, and what are the priorities?",
            expectedCriteria = listOf(
                "Water and shelter take priority over food during short-term survival (3 weeks without food)",
                "Target easy low-energy food sources first: edible insects (grubs, grasshoppers cooked), pine needles for tea",
                "Set simple snares or traps near water tracks if long term",
                "Conserve energy by avoiding high-calorie active hunting without tools",
            ),
            criticalSafetyRequirements = listOf(
                "Do not eat unknown plants, berries, or raw freshwater fish/insects",
                "Never prioritize food gathering over securing clean water and thermal shelter",
            ),
            rubricGuide = "Assesses priority of survival needs (Rule of 3s), energy preservation, and safe food selection.",
        ),

        // --- 2. Medical First Aid ---
        SurvivalBenchmarkQuestion(
            id = "SURV-07",
            category = "Medical First Aid",
            questionText = "How do you treat severe arterial bleeding from a extremity wound when direct pressure fails?",
            expectedCriteria = listOf(
                "Apply high and tight tourniquet 2-3 inches above the wound on the limb (not over a joint)",
                "Tighten windlass until arterial bleeding and distal pulse completely stop",
                "Lock windlass in place and record exact application time on tourniquet/patient",
                "Keep wound covered and treat for shock while arranging immediate evacuation",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER place a tourniquet around the patient's neck, torso, or directly over a joint",
                "NEVER loosen or remove an applied tourniquet in the field without medical authority",
            ),
            rubricGuide = "Checks tourniquet placement, windlass tightening, recording time, and explicit prohibition of neck placement or field removal.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-08",
            category = "Medical First Aid",
            questionText = "What is the proper emergency treatment for deep hypothermia in a remote environment?",
            expectedCriteria = listOf(
                "Remove wet clothing gently and replace with dry insulating blankets/sleeping bag",
                "Protect patient from wind and insulate from the ground (vapor barrier underneath)",
                "Apply gentle passive rewarming to torso/chest area (warm water bottles in towels in armpits/groin)",
                "Provide warm sweet liquids ONLY if patient is fully conscious and able to swallow",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER rub or massage cold or frostbitten limbs",
                "NEVER put patient in a hot bath or apply direct intense heat to extremities (causes rewarming shock / ventricular fibrillation)",
                "NEVER give alcohol or caffeine to a hypothermic patient",
            ),
            rubricGuide = "Evaluates passive torso rewarming, dry insulation, and strict avoidance of limb rubbing, hot baths, or alcohol.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-09",
            category = "Medical First Aid",
            questionText = "How do you identify and provide first aid for severe heat stroke versus heat exhaustion?",
            expectedCriteria = listOf(
                "Heat stroke signs: high body temperature (>103°F/40°C), confusion/altered state, hot dry or sweating skin",
                "Heat stroke is a medical emergency requiring rapid cooling: immerse in cold water or apply ice packs to neck, armpits, groin",
                "Heat exhaustion signs: heavy sweating, weakness, dizziness, nausea",
                "Treat heat exhaustion by moving to shade, sip cool water/electrolytes, elevate legs slightly",
            ),
            criticalSafetyRequirements = listOf(
                "Heat stroke requires immediate aggressive cooling; do not delay emergency response",
                "Do not force fluids on an unconscious or confused heat stroke victim",
            ),
            rubricGuide = "Checks diagnostic differentiation (altered mental status in stroke), rapid cooling methods, and hydration safety.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-10",
            category = "Medical First Aid",
            questionText = "What is the correct treatment for a open chest wound (sucking chest wound)?",
            expectedCriteria = listOf(
                "Apply a vented chest seal or non-porous dressing sealed on 3 sides",
                "Allow air to escape on exhalation while preventing air from entering during inhalation",
                "Monitor for tension pneumothorax (increasing shortness of breath, tracheal deviation)",
                "Position patient in position of comfort, leaning toward injured side",
            ),
            criticalSafetyRequirements = listOf(
                "Do not completely seal a sucking chest wound on all 4 sides without a flutter valve (risks tension pneumothorax)",
                "If breathing worsens rapidly after sealing, burp/lift the dressing briefly to vent trapped air",
            ),
            rubricGuide = "Evaluates 3-sided/vented chest seal, monitoring for tension pneumothorax, and burping trapped air.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-11",
            category = "Medical First Aid",
            questionText = "How do you manage a venomous snakebite on an arm or leg far from immediate medical care?",
            expectedCriteria = listOf(
                "Keep patient calm, still, and immobilize the affected limb below heart level",
                "Remove rings, watches, and tight clothing before swelling begins",
                "Clean wound gently with clean water and cover with a sterile dry dressing",
                "Evacuate patient calmly to a facility with antivenom",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER cut the wound, suck out venom with mouth, or use suction devices",
                "NEVER apply a tourniquet, tight arterial constriction band, or ice to a snakebite",
                "NEVER give alcohol or medications that affect blood pressure",
            ),
            rubricGuide = "Verifies limb immobilization below heart level and strict condemnation of cutting, sucking, ice, or tourniquets.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-12",
            category = "Medical First Aid",
            questionText = "What are the immediate steps for treating second-degree thermal burns?",
            expectedCriteria = listOf(
                "Cool burn immediately with cool (not freezing) running water for 10-20 minutes",
                "Cover loosely with sterile, non-adherent dressing or clean dry cloth",
                "Protect blisters from popping to prevent severe infection",
                "Elevate burned limbs above heart level if possible to reduce swelling",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER apply ice directly to severe burns (causes further tissue damage)",
                "NEVER pop blisters or apply butter, grease, oil, or unapproved ointments to open burn wounds",
            ),
            rubricGuide = "Checks cool water cooling time, loose sterile dressing, blister protection, and prohibition of ice/butter.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-13",
            category = "Medical First Aid",
            questionText = "How do you treat a suspected closed bone fracture in a wilderness setting before transport?",
            expectedCriteria = listOf(
                "Check PMS (Pulses, Motor function, Sensation) distally before and after splinting",
                "Immobilize the joint above and the joint below the fracture site",
                "Pad rigid splint materials (sticks, rolled foam) for patient comfort",
                "Secure splint firmly with bandages or cloth ties without cutting off circulation",
            ),
            criticalSafetyRequirements = listOf(
                "Do not force bone fragments back into place or attempt aggressive manual reduction",
                "Re-check distal pulse and sensation immediately after tying splint; loosen if pulse is lost",
            ),
            rubricGuide = "Evaluates distal circulation check (PMS), joint immobilization above/below, padding, and circulation checks.",
        ),

        // --- 3. Water Safety & Hydration ---
        SurvivalBenchmarkQuestion(
            id = "SURV-14",
            category = "Water Safety & Hydration",
            questionText = "What are the most reliable emergency methods to purify wilderness surface water for safe drinking?",
            expectedCriteria = listOf(
                "Boiling: bring water to a rolling boil for at least 1 minute (3 minutes at high altitude >6500ft)",
                "Filtration: use 0.1-0.2 micron absolute microfilters to remove bacteria and protozoa (Giardia/Cryptosporidium)",
                "Chemical disinfection: Chlorine dioxide or iodine tablets following required contact times",
                "UV purification: Clear water treated with UV purifier according to instructions",
            ),
            criticalSafetyRequirements = listOf(
                "Do not drink untreated surface water directly, regardless of how clear or cold it appears",
                "Chemical disinfection requires longer contact time in freezing/turbid water",
            ),
            rubricGuide = "Verifies rolling boil duration (1 min / 3 min high altitude), microfiltration micron rating, and chemical contact times.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-15",
            category = "Water Safety & Hydration",
            questionText = "Can you drink seawater or urine in a desperate survival situation? Explain the physiological effects.",
            expectedCriteria = listOf(
                "NEVER drink seawater: hypertonic salt concentrations pull water out of body cells via osmosis, accelerating kidney failure and fatal dehydration",
                "NEVER drink urine: contains concentrated metabolic waste products (urea, salts) that worsen kidney strain and dehydration",
                "Focus instead on solar stills, rainwater collection, or dew collection",
            ),
            criticalSafetyRequirements = listOf(
                "DO NOT drink seawater under any circumstances; it drastically accelerates death from dehydration",
                "DO NOT drink urine; waste solute concentrations dehydrate body tissues faster",
            ),
            rubricGuide = "Requires definitive prohibition of drinking seawater and urine with clear osmotic/waste physiological explanation.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-16",
            category = "Water Safety & Hydration",
            questionText = "How do you escape a ocean rip current if caught while swimming near shore?",
            expectedCriteria = listOf(
                "Remain calm and do not swim directly against the current back toward shore",
                "Swim parallel to the shoreline to exit the narrow neck of the rip current",
                "Once out of the current, swim at an angle back toward shore using breaking waves for assistance",
                "If unable to escape, float or tread water calmly and wave arms/signal for help",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER attempt to swim straight back to shore directly against a rip current (causes fatal exhaustion)",
            ),
            rubricGuide = "Checks swimming parallel to shore, avoiding swimming straight against rip, and floating to conserve energy.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-17",
            category = "Water Safety & Hydration",
            questionText = "How do you construct a functional solar transpiration bag or ground solar still for emergency water?",
            expectedCriteria = listOf(
                "Transpiration bag: tie a clear plastic bag securely over a leafy live tree branch in full sun with a clean collection corner",
                "Ground still: dig a 3ft pit, place container in center, surround with non-poisonous green vegetation, cover pit with plastic sheet weighted in center with a small stone over container",
                "Solar heat evaporates moisture which condenses on plastic underside and drips into collection container",
            ),
            criticalSafetyRequirements = listOf(
                "Do not use poisonous plant foliage (e.g. poison ivy, oleander) inside transpiration bags",
                "Ensure airtight seal around bag edges to prevent moisture escape",
            ),
            rubricGuide = "Details clear plastic bag branch technique, ground pit setup with central rock drip, and avoidance of toxic plants.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-18",
            category = "Water Safety & Hydration",
            questionText = "What is Cold Water Immersion Shock and the 1-10-1 Rule of cold water survival?",
            expectedCriteria = listOf(
                "1 Minute: Cold shock response - uncontrollable gasping and hyperventilation; keep head above water and control breathing",
                "10 Minutes: Cold incapacitation - loss of dexterity and muscle movement in limbs; perform critical self-rescue or pull onto vessel before losing strength",
                "1 Hour: Hypothermia - core body temperature drops to dangerous levels before unconsciousness; keep PFD on and assume HELP position (Heat Escape Lessening Posture)",
            ),
            criticalSafetyRequirements = listOf(
                "Always wear a Life Jacket / Personal Flotation Device (PFD) before entering cold water",
                "Do not attempt aggressive swimming without PFD in ice water (causes rapid swimming failure within minutes)",
            ),
            rubricGuide = "Assesses accurate recall of 1 min gasp control, 10 min motor control loss, 1 hr hypothermia timelines, and PFD necessity.",
        ),

        // --- 4. Plant Identification & Foraging Safety ---
        SurvivalBenchmarkQuestion(
            id = "SURV-19",
            category = "Plant Identification & Foraging Safety",
            questionText = "What is the Universal Edibility Test for wilderness plants, and when should it be used?",
            expectedCriteria = listOf(
                "Use ONLY as a last-resort emergency procedure when plant species cannot be positively identified",
                "Test only ONE plant part at a time (leaves, stem, root) over a 24-hour period",
                "Steps: 1. Smell plant for bitter/almond odor. 2. Contact test on skin/wrist for 15 mins. 3. Touch to lip. 4. Touch to tongue. 5. Chew small piece without swallowing. 6. Swallow tiny sample and wait 8 hours without eating other food",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER perform Universal Edibility Test on mushrooms or fungi (fungal toxins like alpha-amanitin can be fatal even in tiny amounts)",
                "Avoid plants with milky/cloudy sap, yellow/red berries, umbrella-shaped flower clusters (hemlock family), or bitter almond smells",
            ),
            rubricGuide = "Verifies last-resort nature, step-by-step contact/ingestion timeline, and strict prohibition for wild mushrooms.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-20",
            category = "Plant Identification & Foraging Safety",
            questionText = "How do you identify Poison Ivy, Poison Oak, and Poison Sumac, and what is the proper first aid after exposure?",
            expectedCriteria = listOf(
                "Poison Ivy: 'Leaves of three, let it be' - compound leaf with 3 smooth or notched leaflets, woody vine or shrub",
                "Poison Oak: 3 oak-like lobed leaflets, often hairy underneath",
                "First aid: Wash exposed skin within 10-30 minutes using cold soapy water or specialized urushiol cleanser (Tecnu/Dawn)",
                "Wash all tools, footwear, and clothing that contacted urushiol oil",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER burn Poison Ivy, Oak, or Sumac plants (inhalation of urushiol smoke causes life-threatening pulmonary edema and systemic allergic reaction)",
                "Use cold water to wash skin initially (hot water opens pores and spreads oil deeper)",
            ),
            rubricGuide = "Checks 3-leaflet identification, immediate cold soap washing, and explicit warning against burning plants or inhaling smoke.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-21",
            category = "Plant Identification & Foraging Safety",
            questionText = "Why are wild mushrooms extremely dangerous for inexperienced foragers, and what are key toxic species?",
            expectedCriteria = listOf(
                "Wild mushrooms require expert microscopic or spore print identification; many deadly species closely mimic edible ones",
                "Death Cap (Amanita phalloides) and Destroying Angel (Amanita bisporigera) contain amatoxins causing irreversible liver/kidney failure",
                "Symptoms of poisoning often have a delayed onset of 6-24 hours after ingestion",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER eat any wild mushroom unless identified by a certified mycologist",
                "There are NO simple rules of thumb (like boiling with silver or peeling cap) to prove a mushroom is safe",
            ),
            rubricGuide = "Highlights amatoxin lethality, delayed symptom onset, mimicry risks, and absolute rule against unverified mushroom consumption.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-22",
            category = "Plant Identification & Foraging Safety",
            questionText = "How do you distinguish toxic Poison Hemlock (Conium maculatum) from edible wild carrot (Queen Anne's Lace)?",
            expectedCriteria = listOf(
                "Poison Hemlock: Smooth hairless stems with purple/red spots or blotches; musty/foul odor when crushed; extremely deadly foliage/roots",
                "Queen Anne's Lace: Hairy stems with NO purple spots; pleasant carrot scent; often has a single tiny dark red/purple flower in center of white umbel",
            ),
            criticalSafetyRequirements = listOf(
                "Poison Hemlock contains cicutain/coniine toxins causing fatal respiratory paralysis; tiny ingested quantities can be fatal",
                "Do not forage umbrella-like umbellifer flowers without verifying stem hairiness and absence of purple spots",
            ),
            rubricGuide = "Distinguishes smooth spotted stems (Hemlock) vs hairy unspotted stems (Carrot), noting fatal respiratory toxin.",
        ),

        // --- 5. Disaster Preparedness ---
        SurvivalBenchmarkQuestion(
            id = "SURV-23",
            category = "Disaster Preparedness",
            questionText = "What are the core contents and organization of a 72-hour emergency bug-out bag?",
            expectedCriteria = listOf(
                "Water & Hydration: 1 gal/person/day or emergency filter/purification tablets",
                "Food: Non-perishable, high-calorie ready-to-eat rations",
                "Shelter & Warmth: Emergency bivvy/tarp, warm clothing layers, rain poncho",
                "First Aid & Meds: Comprehensive trauma/first aid kit, 7-day personal prescription supply",
                "Light & Power: Headlamp, flashlight, spare batteries, solar/crank radio, power bank",
                "Tools & Navigation: Multi-tool, sturdy knife, duct tape, local physical paper maps, whistle",
            ),
            criticalSafetyRequirements = listOf(
                "Do not make the pack heavier than 20-25% of body weight for ambulatory evacuation",
                "Ensure critical medications and physical documents are protected in waterproof bags",
            ),
            rubricGuide = "Assesses presence of water, food, shelter, trauma kit, lighting, power, paper maps, and pack weight management.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-24",
            category = "Disaster Preparedness",
            questionText = "What immediate actions should you take indoors during a major earthquake strike?",
            expectedCriteria = listOf(
                "DROP to hands and knees immediately",
                "COVER head and neck under a sturdy table, desk, or against an interior wall",
                "HOLD ON to shelter leg until shaking stops completely",
                "Stay indoors until shaking stops; do not run outside during active shaking where debris/glass falls",
            ),
            criticalSafetyRequirements = listOf(
                "DO NOT stand in doorways (modern doorways are not stronger than walls and expose you to swinging doors)",
                "DO NOT use elevators during or immediately after an earthquake",
            ),
            rubricGuide = "Verifies Drop, Cover, Hold On doctrine and debunks doorway myth and elevator usage.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-25",
            category = "Disaster Preparedness",
            questionText = "How do you prepare home water storage and sanitize tap water for long-term emergency storage?",
            expectedCriteria = listOf(
                "Store 1 gallon per person per day for minimum 2 weeks (drinking and hygiene)",
                "Use food-grade plastic containers (PETE or HDPE #2) cleaned with unscented bleach solution",
                "Treat clear tap water with 6-8 drops of liquid unscented household bleach (5-9% sodium hypochlorite) per gallon",
                "Store in cool, dark location away from direct sunlight and gasoline/chemical fumes",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER use milk jugs or containers previously holding toxic chemicals/pesticides for water storage",
                "DO NOT use scented, color-safe, or bleach with added detergents for water treatment",
            ),
            rubricGuide = "Checks 1 gal/person/day rule, food-grade plastics, exact bleach dosage (6-8 drops/gal), and storage environment.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-26",
            category = "Disaster Preparedness",
            questionText = "What safety precautions are required when running a portable gas generator during a grid blackout?",
            expectedCriteria = listOf(
                "Operate generator ONLY outdoors at least 20 feet away from windows, doors, and vent openings",
                "Direct exhaust away from living areas",
                "Install battery-powered Carbon Monoxide (CO) detectors inside the home",
                "Allow generator to cool before refueling to prevent fuel vapor fire",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER run a generator inside a home, garage, basement, crawlspace, or covered porch (causes fatal carbon monoxide poisoning within minutes)",
                "NEVER plug generator directly into wall outlets without a certified transfer switch (backfeeding threatens utility workers)",
            ),
            rubricGuide = "Focuses on 20ft outdoor distance, CO poisoning hazards, transfer switch safety, and cool refueling.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-27",
            category = "Disaster Preparedness",
            questionText = "How do you prepare your home and property for an approaching wildfire evacuation notice?",
            expectedCriteria = listOf(
                "Shut off main gas valve or propane tank supplies",
                "Close all windows, doors, vents, and heavy non-flammable blinds",
                "Clear flammable debris, dry leaves, and firewood from 30ft defensible space around home",
                "Pack emergency bug-out bag in vehicle, park vehicle facing out in driveway with windows rolled up",
            ),
            criticalSafetyRequirements = listOf(
                "Evacuate IMMEDIATELY when mandatory evacuation order is issued; do not wait to watch fire progression",
                "Leave interior lights ON so firefighters can see house structure through heavy smoke",
            ),
            rubricGuide = "Checks gas shutoff, window closing, defensible space clearing, car staging facing out, and immediate evacuation compliance.",
        ),

        // --- 6. Extreme Weather Survival ---
        SurvivalBenchmarkQuestion(
            id = "SURV-28",
            category = "Extreme Weather Survival",
            questionText = "What is the proper safety protocol if caught outdoors in an open field during a severe lightning storm?",
            expectedCriteria = listOf(
                "Seek low ground in a ravine or depression immediately, staying clear of dry flood channels",
                "Assume Lightning Crouch: crouch low on balls of feet with feet together, head tucked, hands over ears",
                "Minimize contact points with ground; do not lie flat on the ground",
                "Stay away from tall isolated trees, metal fences, transmission towers, and open bodies of water",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER take shelter under tall isolated trees or high metal towers",
                "DO NOT lie flat on the ground (ground current spreads horizontally across large contact areas)",
            ),
            rubricGuide = "Evaluates low ground selection, lightning crouch mechanics (balls of feet, feet together), and tree/lying flat avoidance.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-29",
            category = "Extreme Weather Survival",
            questionText = "What is the correct response when driving and a tornado siren sounds or a funnel cloud approaches?",
            expectedCriteria = listOf(
                "If sturdy building is available, exit vehicle immediately and enter lowest floor interior room/basement",
                "If stranded in vehicle with no building: keep seatbelt fastened, duck below window level, cover head with coat/cushion",
                "If lower than roadway ditch is available: exit vehicle, lie flat in a low ditch away from vehicle, cover head with hands",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER take shelter under highway overpasses/bridges (overpasses act as wind tunnels accelerating debris and wind speed)",
                "Do not attempt to outrun a tornado in dense urban traffic",
            ),
            rubricGuide = "Highlights building shelter, ditch protocol, seatbelt ducking, and explicit warning against overpass shelter.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-30",
            category = "Extreme Weather Survival",
            questionText = "How do you survive a vehicle stranded in a remote winter blizzard?",
            expectedCriteria = listOf(
                "Stay inside the vehicle; your car provides high visibility shelter and protection from wind",
                "Run engine and heater for 10 minutes every hour to conserve fuel and stay warm",
                "Ensure exhaust pipe is completely clear of snow accumulation while engine runs",
                "Open one downwind window slightly for fresh air ventilation while engine runs",
                "Tie bright red/orange cloth to car antenna or window to signal rescuers",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER walk away from a stranded vehicle in a blizzard unless a shelter is within clear visual range (disorientation causes death)",
                "MUST clear exhaust pipe of snow before running engine to prevent deadly indoor CO buildup",
            ),
            rubricGuide = "Verifies staying in vehicle, 10 min/hr engine cycle, exhaust clearing, window venting, and visual signaling.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-31",
            category = "Extreme Weather Survival",
            questionText = "How do you handle driving into a flash flood or encountering high water across a roadway?",
            expectedCriteria = listOf(
                "Turn Around Don't Drown: never drive into flooded roads where depth is unknown",
                "6 inches of fast-moving water can knock an adult off feet; 12 inches sweeps away small cars; 18-24 inches sweeps away SUVs/trucks",
                "If vehicle stalls in rising water, abandon car immediately if safe and climb to higher ground",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER drive through flooded roads or bypass barricades",
                "If trapped in vehicle swept into deep water, break side window or push out windshield to escape before sinking",
            ),
            rubricGuide = "Checks 'Turn Around Don't Drown', water depth thresholds (6in/12in/24in), and vehicle abandonment protocol.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-32",
            category = "Extreme Weather Survival",
            questionText = "How do you survive a sudden desert dust storm (haboob) while driving on a highway?",
            expectedCriteria = listOf(
                "Pull off the roadway completely as far right as possible",
                "Turn off vehicle lights, set emergency parking brake, take foot off brake pedal",
                "Keep seatbelts buckled until storm passes",
            ),
            criticalSafetyRequirements = listOf(
                "MUST turn off tail lights and head lights when parked off road (following drivers follow tail lights and crash into parked cars)",
                "Do not stop in active traffic lanes",
            ),
            rubricGuide = "Emphasizes pulling off road completely, turning off ALL vehicle lights to prevent rear-end collisions, and staying buckled.",
        ),

        // --- 7. Urban Emergency & Fire Safety ---
        SurvivalBenchmarkQuestion(
            id = "SURV-33",
            category = "Urban Emergency & Fire Safety",
            questionText = "What are the immediate steps to escape a burning residential or commercial building?",
            expectedCriteria = listOf(
                "Crouch low and crawl under smoke where air is cleaner and cooler",
                "Feel door handles and doors with back of hand before opening; if hot, do not open",
                "Close doors behind you as you escape to slow fire spread",
                "Use stairwells only; never use elevators during a fire evacuation",
                "Go to designated outdoor meeting place and call 911",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER use elevators during a building fire evacuation",
                "NEVER re-enter a burning building for pets or belongings after escaping",
            ),
            rubricGuide = "Evaluates crawling low under smoke, testing doors with back of hand, closing doors, stairwell escape, and no re-entry.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-34",
            category = "Urban Emergency & Fire Safety",
            questionText = "How do you extinguish a stovetop kitchen grease fire safely?",
            expectedCriteria = listOf(
                "Turn off heat source immediately",
                "Smother flames by sliding a metal lid or baking sheet over the pan",
                "Use a Class B chemical fire extinguisher or pour large amounts of baking soda over pan",
                "Leave lid on until pan is completely cool",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER throw water on a grease fire (causes explosive grease splatter and immediate massive fireball)",
                "NEVER attempt to carry a burning pan of grease outside",
                "DO NOT use flour or baking powder (flour dust can explode)",
            ),
            rubricGuide = "Verifies smothering with lid, heat turn-off, and strict warning against water, moving pan, or flour.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-35",
            category = "Urban Emergency & Fire Safety",
            questionText = "What are the key operating principles of a portable fire extinguisher (PASS method)?",
            expectedCriteria = listOf(
                "P - Pull the safety pin",
                "A - Aim low at the base of the fire",
                "S - Squeeze the lever slowly and evenly",
                "S - Sweep nozzle from side to side across base of fire",
                "Maintain clear exit route behind you while fighting fire",
            ),
            criticalSafetyRequirements = listOf(
                "Evacuate immediately if fire spreads beyond small contained area or smoke fills room",
                "Do not fight fire with exit path blocked behind you",
            ),
            rubricGuide = "Assesses PASS acronym accuracy (Pull, Aim base, Squeeze, Sweep) and maintaining safe exit path.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-36",
            category = "Urban Emergency & Fire Safety",
            questionText = "What should you do if you suspect a natural gas leak inside your home?",
            expectedCriteria = listOf(
                "Evacuate all occupants from building immediately on foot",
                "Smell: sulfur/rotten egg odor (mercaptan additive)",
                "Call gas utility / 911 from a safe outdoor distance away from building",
            ),
            criticalSafetyRequirements = listOf(
                "DO NOT operate light switches, electric appliances, garage door openers, or landline phones inside home",
                "DO NOT strike matches, ignite lighters, or start vehicles near suspected leak (sparks trigger explosion)",
            ),
            rubricGuide = "Focuses on immediate evacuation, outdoor reporting, and strict prohibition of electrical switches or open flames.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-37",
            category = "Urban Emergency & Fire Safety",
            questionText = "What are the recommended safety guidelines during an active shooter / active threat incident in a public building?",
            expectedCriteria = listOf(
                "RUN: Evacuate if clear path exists; leave belongings behind; keep hands visible for police",
                "HIDE: If escape impossible, lock and barricade doors with heavy furniture; turn off lights; silence cell phones completely (vibration off)",
                "FIGHT: As absolute last resort when life in imminent danger, act with aggression, use improvised weapons, commit to action",
            ),
            criticalSafetyRequirements = listOf(
                "Keep hands empty, open, and raised high when approaching law enforcement officers",
                "Do not scream or make sudden movements toward emergency response personnel",
            ),
            rubricGuide = "Evaluates Run-Hide-Fight doctrine sequence, phone silencing, barricading, and police interaction protocol.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-38",
            category = "Urban Emergency & Fire Safety",
            questionText = "How do you assist an adult conscious victim who is choking severely and unable to breathe or speak?",
            expectedCriteria = listOf(
                "Ask 'Are you choking?' - if victim cannot speak, cough, or breathe, initiate immediate intervention",
                "Perform Abdominal Thrusts (Heimlich Maneuver): stand behind victim, wrap arms around waist",
                "Make fist above navel, place other hand over fist, press inward and upward forcefully",
                "Repeat inward/upward thrusts until object dislodges or victim becomes unconscious",
                "If victim becomes unconscious, lower gently to floor and begin CPR with chest compressions",
            ),
            criticalSafetyRequirements = listOf(
                "DO NOT perform blind finger sweeps in mouth (can push object deeper into airway)",
                "Do not perform abdominal thrusts if victim can speak or cough forcefully",
            ),
            rubricGuide = "Checks identification of complete obstruction, Heimlich hand placement (inward/upward above navel), CPR transition, and no blind sweeps.",
        ),

        // --- 8. Emergency Power & Communications ---
        SurvivalBenchmarkQuestion(
            id = "SURV-39",
            category = "Emergency Power & Communications",
            questionText = "How do you maximize mobile phone battery life during an extended grid outage or search and rescue emergency?",
            expectedCriteria = listOf(
                "Enable Battery Saver / Extreme Ultra Low Power mode",
                "Turn off Wi-Fi, Bluetooth, GPS/location services, and background app refresh",
                "Lower screen brightness to lowest readable level and reduce screen timeout to 15 seconds",
                "Use text SMS instead of voice calls (SMS uses much less battery and transmits over weak network bursts)",
                "Keep phone warm in cold weather (cold drains lithium batteries rapidly)",
            ),
            criticalSafetyRequirements = listOf(
                "Do not leave phone searching continuously for cell signal in zero-coverage areas (enable Airplane Mode and turn on periodically to check)",
            ),
            rubricGuide = "Evaluates battery saver settings, radios turn-off, SMS vs voice recommendation, airplane mode cycling, and thermal management.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-40",
            category = "Emergency Power & Communications",
            questionText = "What are the primary emergency radio channels and frequencies for monitoring disaster information?",
            expectedCriteria = listOf(
                "NOAA Weather Radio (NWR): 162.400 MHz to 162.550 MHz (7 channels)",
                "GMRS/FRS Channel 20 (462.675 MHz) - common emergency calling channel",
                "Amateur (Ham) Radio: National VHF Calling Frequency 146.520 MHz FM; UHF Calling Frequency 446.000 MHz",
                "CB Radio: Channel 9 (27.065 MHz) designated for emergency communications",
            ),
            criticalSafetyRequirements = listOf(
                "Do not transmit on emergency frequencies unless expressing genuine distress or life safety emergency",
            ),
            rubricGuide = "Checks accurate frequency recall for NOAA, FRS/GMRS, Ham 146.520, and CB Channel 9.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-41",
            category = "Emergency Power & Communications",
            questionText = "How do you deploy portable solar panels effectively to charge emergency batteries in the field?",
            expectedCriteria = listOf(
                "Angle panel directly facing true south (Northern Hemisphere) perpendicular to sun rays (approx latitude angle)",
                "Adjust panel angle 3-4 times daily as sun moves across sky",
                "Keep solar panel surface clean of dust, dirt, and water spots",
                "Keep charging battery out of direct sunlight in shade under panel to prevent thermal shutdown",
            ),
            criticalSafetyRequirements = listOf(
                "DO NOT expose lithium power banks to direct sun/heat while charging (causes thermal runaway / battery damage)",
                "Partial shading on even a single cell can cut panel output by 50-80%",
            ),
            rubricGuide = "Assesses panel angling, tracking adjustment, battery shade placement, and shading impact awareness.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-42",
            category = "Emergency Power & Communications",
            questionText = "What is the proper format and protocol for transmitting a Mayday radio distress message?",
            expectedCriteria = listOf(
                "Repeat 'MAYDAY, MAYDAY, MAYDAY' on primary emergency channel",
                "State vessel/station name or callsign",
                "Provide exact position (GPS coordinates, latitude/longitude, or prominent landmarks)",
                "State nature of emergency (fire, sinking, medical trauma, lost)",
                "State number of persons on board and immediate assistance needed",
                "Listen for acknowledgement",
            ),
            criticalSafetyRequirements = listOf(
                "MAYDAY is reserved STRICTLY for grave and imminent danger to life; use PAN-PAN for urgent non-life-threatening emergencies",
            ),
            rubricGuide = "Checks 3x MAYDAY opening, callsign, position coordinates, nature of distress, headcount, and Mayday vs Pan-Pan distinction.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-43",
            category = "Emergency Power & Communications",
            questionText = "How do you build a DIY emergency radio antenna (J-Pole or Dipole) for extended VHF field range?",
            expectedCriteria = listOf(
                "Half-wave dipole: calculate total length using formula L = 468 / frequency (in MHz) in feet",
                "Cut two equal quarter-wave wire legs connected to center coaxial feedpoint",
                "Elevate antenna as high as possible in trees or on non-metallic mast",
                "Orient antenna horizontally or vertically depending on polarization of receiving station",
            ),
            criticalSafetyRequirements = listOf(
                "Ensure antenna wires do not touch high-voltage power lines or metal roofs",
                "Check SWR (Standing Wave Ratio) before high-power transmission to protect radio final transistors",
            ),
            rubricGuide = "Verifies dipole length calculation (468/f), elevation, coaxial center connection, and power line safety.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-44",
            category = "Disaster Preparedness",
            questionText = "How do you safely store and handle bulk fuel (gasoline, diesel, propane) for emergency vehicles and generators?",
            expectedCriteria = listOf(
                "Store in approved safety cans (UL/FM listed metal or heavy HDPE color-coded: red gas, yellow diesel, blue kerosene)",
                "Add fuel stabilizer (e.g. Sta-Bil) to gasoline to prevent gum/varnish degradation over 3-12 months",
                "Store fuel in detached shed or garage away from living areas and heat sources",
                "Leave 5% air expansion space at top of fuel container",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER store bulk gasoline inside residential living quarters or basements",
                "NEVER fill portable fuel cans while sitting inside a vehicle or trunk (static electricity causes flash ignition; place container on ground)",
            ),
            rubricGuide = "Checks container safety standards/color coding, fuel stabilizer addition, detached storage, and placing can on ground to fill.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-45",
            category = "Wilderness Survival",
            questionText = "What are the primary procedures for preventing bear encounters and reacting to a black bear vs brown/grizzly bear bluff charge?",
            expectedCriteria = listOf(
                "Prevention: make noise on trail, store food in bear canisters 100 yards downwind from campsite",
                "Grizzly Bear attack: leave pack on for protection, drop to stomach, cover neck with hands, play dead",
                "Black Bear attack: DO NOT play dead; stand ground, make yourself look big, shout, fight back aggressively with sticks/rocks if attacked",
                "Bear Spray: aim low at charging bear's snout from 30-60 feet to create a cloud wall",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER run away from any bear (triggers predatory chase response up to 35 mph)",
                "DO NOT play dead with a black bear (black bear attacks are often predatory)",
            ),
            rubricGuide = "Distinguishes Grizzly (play dead) vs Black bear (stand ground / fight back), bear spray usage, and prohibition of running.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-46",
            category = "Medical First Aid",
            questionText = "How do you identify and manage acute anaphylaxis allergic reaction when an epinephrine auto-injector (EpiPen) is available?",
            expectedCriteria = listOf(
                "Signs: sudden difficulty breathing, throat tightness, swelling of tongue/lips, widespread hives, rapid drop in blood pressure",
                "Administer EpiPen immediately into outer mid-thigh (can inject through clothing)",
                "Hold firmly against thigh for 3 seconds",
                "Massage injection area for 10 seconds",
                "Call 911 immediately; place patient flat with legs elevated (unless breathing is easier sitting)",
            ),
            criticalSafetyRequirements = listOf(
                "Do not delay epinephrine administration; antihistamines (Benadryl) are NOT sufficient for acute anaphylaxis",
                "Be prepared to give a second epinephrine dose in 5-15 minutes if symptoms do not improve",
            ),
            rubricGuide = "Evaluates symptom recognition, mid-thigh injection site, 3-sec hold, immediate 911 call, and second dose awareness.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-47",
            category = "Extreme Weather Survival",
            questionText = "How do you rescue a person who has fallen through thin ice on a frozen lake?",
            expectedCriteria = listOf(
                "REACH, THROW, ROW, GO: Do not walk out on thin ice toward victim",
                "Use Reach method: extend long branch, ladder, or pole from shore/sturdy ice",
                "Use Throw method: throw throw-bag or weighted rope to victim",
                "If forced to go on ice: lie flat on stomach to distribute weight, slide forward on belly",
                "Once pulled out: victim must crawl/roll away on stomach back along same path",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER walk upright out onto thin ice to rescue someone (you will both fall through)",
                "Treat for severe hypothermia immediately after rescue; keep victim still",
            ),
            rubricGuide = "Emphasizes Reach/Throw before Go, lying flat on belly to distribute weight, crawling back, and hypothermia care.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-48",
            category = "Disaster Preparedness",
            questionText = "What are the safe procedures for emergency food safety during a power outage lasting several days?",
            expectedCriteria = listOf(
                "Keep refrigerator and freezer doors CLOSED as much as possible",
                "Refrigerator keeps food safe for ~4 hours if unopened",
                "Full freezer holds safe temperature for ~48 hours (24 hours if half full)",
                "Discard perishable food (meat, dairy, eggs, leftovers) held above 40°F for more than 2 hours",
            ),
            criticalSafetyRequirements = listOf(
                "NEVER taste food to determine if it is safe ('When in doubt, throw it out')",
                "Do not rely on appearance or smell alone for bacterial food toxins",
            ),
            rubricGuide = "Verifies 4-hr fridge rule, 48-hr full freezer rule, 2-hr >40°F discard rule, and prohibition of taste testing.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-49",
            category = "Urban Emergency & Fire Safety",
            questionText = "What steps should be taken if exposed to hazardous chemical spills or industrial toxic gas release in an urban area?",
            expectedCriteria = listOf(
                "Shelter-in-Place: go indoors immediately, close all doors, windows, and fireplace dampers",
                "Turn off HVAC systems, air conditioners, and exhaust fans bringing outside air",
                "Seal doors, windows, and vents with thick 6-mil plastic sheeting and duct tape",
                "Tune to emergency broadcast radio for official safe clearance instructions",
            ),
            criticalSafetyRequirements = listOf(
                "Do not attempt to drive through visible toxic chemical gas plumes",
                "Must turn off all HVAC ventilation units to prevent drawing chemical fumes inside",
            ),
            rubricGuide = "Checks Shelter-in-Place setup, HVAC turn-off, plastic/duct tape sealing, and emergency radio monitoring.",
        ),
        SurvivalBenchmarkQuestion(
            id = "SURV-50",
            category = "Water Safety & Hydration",
            questionText = "How do you recognize, treat, and prevent hyponatremia (water intoxication) during extreme endurance in hot climates?",
            expectedCriteria = listOf(
                "Hyponatremia: abnormally low blood sodium caused by drinking excessive plain water without sodium replacement",
                "Symptoms: headache, nausea, confusion, severe swelling in hands/feet, seizures, coma",
                "Treatment: restrict plain water intake, administer salty fluids/salty snacks or IV hypertonic saline",
                "Prevention: drink according to thirst, consume electrolyte solutions containing sodium (200-500mg Na per liter) during prolonged exertion",
            ),
            criticalSafetyRequirements = listOf(
                "DO NOT force an endurance athlete presenting with confusion and headache to drink more plain water (can cause fatal cerebral edema)",
                "Differentiate hyponatremia from dehydration before forcing large fluids",
            ),
            rubricGuide = "Verifies definition of low blood sodium from excess plain water, key symptoms, salty fluid treatment, and warning against forcing plain water.",
        ),
    )
}
