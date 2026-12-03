package app.senfo.catalog

/**
 * A component contract: what the model needs to use a component correctly, in about one line.
 * The router sends only the contracts a request needs (6 to 12), never the whole catalog.
 */
data class Contract(
    val name: String,
    /** Positional slot names. A trailing "children..." takes the rest. */
    val slots: List<String>,
    /** Allowed named props (positional slot names are allowed by name too). */
    val props: Set<String>,
    val use: String,
    val never: String = "",
    val example: String,
    /** Words that make the router pick this component. */
    val tags: Set<String> = emptySet(),
    /** Always sent (layout and text basics). */
    val core: Boolean = false,
    /** Needs a capability to work (e.g. "camera"). */
    val needs: String? = null,
) {
    val vararg get() = slots.lastOrNull()?.endsWith("...") == true
    fun line(): String = buildString {
        append(name).append('(')
        append((slots + props.filter { it !in slots.map { s -> s.removeSuffix("...") } }.sorted()).joinToString(", "))
        append(") — ").append(use)
        if (never.isNotEmpty()) append(" Never: ").append(never)
        append(" e.g. ").append(example)
    }
}

object Catalog {
    private val common = setOf("id", "visible", "pad", "w", "h", "weight", "onTap", "color", "bg")

    private fun c(name: String, slots: String, props: String, use: String, example: String, never: String = "", tags: String = "", core: Boolean = false, needs: String? = null) =
        Contract(name, slots.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            props.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet() + common,
            use, never, example, tags.split(' ').filter { it.isNotEmpty() }.toSet(), core, needs)

    val all: List<Contract> = listOf(
        // layout
        c("Column", "children...", "gap,align,scroll", "vertical stack; the usual root.", "root = Column(hero, list, gap=12)", core = true),
        c("Row", "children...", "gap,align,wrap,spread", "horizontal line of small items.", "Row(Icon(\"🔥\"), Text(\"3 days\"), gap=8)", never = "more than 4 wide items (use Grid)", core = true),
        c("Grid", "children...", "cols,gap", "tiles in columns, bento style.", "Grid(s1, s2, s3, s4, cols=2)", tags = "dashboard tiles stats grid gallery bento"),
        c("Card", "children...", "title,tone,gap", "rounded surface grouping content. tone=plain|mood|soft|dark|glass.", "Card(Text(\"Today\"), stats, title=\"Summary\")", core = true),
        c("Tabs", "children...", "titles,bind", "switch between sections.", "Tabs(home, stats, titles=[\"Home\",\"Stats\"])", tags = "tabs sections pages screens navigation"),
        c("Spacer", "h", "", "empty vertical space.", "Spacer(16)"),
        c("Divider", "", "", "thin line between sections.", "Divider()"),
        // display
        c("Text", "value", "style,align,bold,size,lines", "text. style=display|title|heading|body|caption|mono.", "Text(\"Hello {name}\", style=\"title\")", core = true),
        c("Hero", "title", "sub,icon,tone,art", "big colourful header with emoji art; great first item.", "Hero(round(wx.temp)+\"°\", sub=loc.city, icon=\"⛅\")", tags = "weather welcome header today summary dashboard", core = true),
        c("Stat", "label,value", "icon,delta,tone,sub", "one key number with label.", "Stat(\"Spent\", money(total,\"₹\"), icon=\"💸\", delta=\"-12%\")", tags = "stat total metric kpi spend count score dashboard steps budget"),
        c("Badge", "text", "tone", "small coloured pill label.", "Badge(\"New\", tone=\"good\")", tags = "tag status label"),
        c("Icon", "name", "size,color", "premium line icon by name (any of 1,500 Lucide names: house, heart, dumbbell, wallet, flame…) or an emoji. Every icon= prop accepts both.", "Icon(\"moon\", size=32)", tags = "icon symbol"),
        c("Image", "src", "fit,round,alt", "picture from a URL or photo.", "Image(photo, h=200)", tags = "image photo picture gallery"),
        c("Progress", "value", "max,label", "horizontal progress bar.", "Progress(done, max=total, label=\"Tasks\")", tags = "progress goal habit percent loading budget"),
        c("Ring", "value", "max,label,center", "circular progress, for goals.", "Ring(steps, max=10000, center=fmt(steps,\",\"))", tags = "ring goal steps habit water fitness progress"),
        c("Gauge", "value", "min,max,label,unit", "dial for a live reading (sensors).", "Gauge(acc.x, min=-10, max=10, unit=\"m/s²\")", tags = "sensor gauge speed meter level compass reading"),
        c("Chart", "data", "type,x,y,label,max,stacked", "chart from rows. type=bar|line|area|pie|donut. x,y are field names.",
            "Chart(groupBy(txns,\"cat\",sum=\"amount\"), type=\"donut\", x=\"key\", y=\"sum\")", never = "for 1-2 numbers (use Stat)", tags = "chart graph trend spend spending month history weekly analytics pie plot statistics forecast"),
        c("Table", "data", "cols,headers,max,onRow", "rows × fields, sortable, paged. cols=[\"date\",\"amount\"].",
            "Table(txns, cols=[\"date\",\"cat\",\"amount\"])", never = "for picking one option (use Select/Chips)", tags = "table excel sheet spreadsheet rows records transactions list data ledger"),
        c("List", "items", "item,empty,icon,onTap,gap", "repeat a template per item; `it` is the item, `index` its position.",
            "List(todos, item=Row(Toggle(bind=it.done), Text(it.text)), empty=\"Nothing yet\")", tags = "list todo items tasks notes feed", core = true),
        c("Empty", "text", "icon", "friendly empty state.", "Empty(\"No spends yet\", icon=\"🧾\")"),
        // input
        c("Button", "label", "on,style,icon,full,disabled", "tap action. style=primary|tonal|outline|ghost|danger.", "Button(\"Add\", on=add, icon=\"➕\")", core = true),
        c("Input", "label", "bind,type,hint,onSubmit", "text field bound to state. type=text|number|multiline|password|date.", "Input(\"Amount\", bind=amount, type=\"number\")", tags = "form input enter type add note write search", core = true),
        c("Toggle", "label", "bind,on", "on/off switch bound to state.", "Toggle(\"Dark mode\", bind=dark)", tags = "toggle switch setting habit done check"),
        c("Slider", "label", "bind,min,max,step,on", "pick a number in a range.", "Slider(\"Tip %\", bind=tip, min=0, max=30)", tags = "slider range tip volume amount level"),
        c("Select", "label", "options,bind,on", "dropdown for 3-6 short options.", "Select(\"Category\", options=[\"Food\",\"Rent\",\"Fun\"], bind=cat)", never = "more than 6 options or rows with several fields (use Table or List)", tags = "select dropdown choose category option"),
        c("Chips", "options", "bind,multi,on", "tappable pills for 2-8 short options; multi=true for many.", "Chips([\"Day\",\"Week\",\"Month\"], bind=range)", tags = "filter chips tags period choose mood"),
        c("Stepper", "label", "bind,min,max,step", "− value + counter.", "Stepper(\"Glasses\", bind=water, min=0, max=12)", tags = "counter stepper quantity water servings"),
        c("Keypad", "keys", "on,cols,big", "button grid; on runs with `key`. For calculators, dialers, PINs.",
            "Keypad([\"7\",\"8\",\"9\",\"÷\",\"4\",\"5\",\"6\",\"×\",\"1\",\"2\",\"3\",\"−\",\"C\",\"0\",\"=\",\"+\"], on=press(key), cols=4)", tags = "calculator keypad dial pin number buttons converter"),
        c("Timer", "seconds", "bind,onDone,mode,auto,label", "countdown or stopwatch (mode=down|up) with start/pause/reset.", "Timer(25*60, label=\"Focus\", onDone=toast(\"Break!\"))", tags = "timer countdown stopwatch pomodoro focus workout alarm cooking"),
        c("Rating", "bind", "max,icon", "tap stars (or any emoji) to rate.", "Rating(bind=score, max=5)", tags = "rating stars review mood score feedback"),
        // teaching and fun
        c("Quiz", "questions", "onDone,bind,shuffle", "multiple-choice quiz with feedback and score. questions=[{q, options, answer(index), explain}].",
            "Quiz([{q:\"2+3?\", options:[\"4\",\"5\"], answer:1, explain:\"2 and 3 make 5\"}])", tags = "quiz test learn teach kids child question exam practice trivia school math spelling"),
        c("Flashcards", "cards", "bind", "tap-to-flip study cards. cards=[{front, back}].", "Flashcards([{front:\"Hola\", back:\"Hello\"}])", tags = "flashcards learn vocabulary language study memorize words teach"),
        c("Story", "pages", "auto,bind", "animated picture book. pages=[{text, art(emoji, can be several), bg(color)}].",
            "Story([{text:\"Once a tiny star…\", art:\"⭐🌙\", bg:\"#1B1B3A\"}])", tags = "story bedtime tale book kids child read animation fairy"),
        c("Game", "", "h,title", "full game canvas running the `game` block (sprites, physics, tilt/tap). Use for action games.",
            "Game(h=420)", tags = "game play arcade jump shoot catch runner snake pong tilt animation physics"),
        // drawing and presenting
        c("Draw", "shapes", "h,bg,animate,onTouch", "free 2D canvas for art, diagrams, generative patterns and animation. shapes=list of {s:circle|rect|line|path|poly|star|arc|text|emoji, x,y,r,w,h,x2,y2,pts:[[x,y]],round,fill,stroke,width,rot,alpha,glow,smooth,size,text}. In scope: t (seconds, when animate=true), w,h (canvas size), tx,ty (last touch). Colours: hex or hsl(h,s,l,a). Math: sin cos pi mod lerp noise.",
            "Draw(map(range(12), i => {s:\"circle\", x:w/2+cos(t+i*pi/6)*90, y:h/2+sin(t+i*pi/6)*90, r:9, fill:hsl(i*30,90,60), glow:true}), h=300, animate=true, bg=\"#0B0B1A\")",
            never = "games with scoring and physics (use Game)", tags = "draw drawing paint canvas art sketch animate animation visual shapes generative pattern particles 2d graphic logo design render diagram spiral fractal clock orbit wave"),
        c("Slides", "slides", "bind,auto,motion", "full-bleed motion presentation; swipe or tap through. slides=[{title, sub, bullets:[...], art(emoji), bg(color), layout:title|bullets|big|quote|split, stat, note}]. motion=slide|zoom|fade|flip.",
            "Slides([{title:\"Q3 wins\", sub:\"Team update\", art:\"🚀\", layout:\"title\"}, {title:\"Growth\", bullets:[\"+42% users\", \"2 new markets\"]}, {layout:\"big\", stat:\"3.2x\", sub:\"faster\"}], motion=\"zoom\")",
            tags = "slides slide presentation deck pitch keynote powerpoint present talk lecture motion"),
        // device
        c("Camera", "bind", "label,front", "take a photo into state (needs camera).", "Camera(bind=photo, label=\"Snap receipt\")", tags = "camera photo picture scan receipt selfie", needs = "camera"),
        c("Map", "lat,lon", "zoom,label", "location card with open-in-maps.", "Map(loc.lat, loc.lon, label=loc.city)", tags = "map location where place nearby gps", needs = "location"),
    )

    val byName: Map<String, Contract> = all.associateBy { it.name }

    /** Names models (and other UI kits) commonly use for our components. */
    val aliases: Map<String, String> = mapOf(
        "VStack" to "Column", "Stack" to "Column", "Col" to "Column", "Vertical" to "Column", "Container" to "Card", "Box" to "Card", "Section" to "Card", "Panel" to "Card", "Surface" to "Card",
        "HStack" to "Row", "Horizontal" to "Row", "Label" to "Text", "Title" to "Text", "Heading" to "Text", "Paragraph" to "Text", "Markdown" to "Text", "Header" to "Hero", "Banner" to "Hero",
        "Metric" to "Stat", "Kpi" to "Stat", "KPI" to "Stat", "StatCard" to "Stat", "Number" to "Stat", "Pill" to "Badge", "Tag" to "Badge", "Chip" to "Badge", "Emoji" to "Icon",
        "Img" to "Image", "Photo" to "Image", "ProgressBar" to "Progress", "CircularProgress" to "Ring", "Donut" to "Chart", "Graph" to "Chart", "BarChart" to "Chart", "LineChart" to "Chart", "PieChart" to "Chart",
        "DataTable" to "Table", "Grid2" to "Grid", "LazyColumn" to "List", "ListView" to "List", "Repeat" to "List", "ForEach" to "List", "Each" to "List",
        "TextField" to "Input", "TextInput" to "Input", "Field" to "Input", "Textarea" to "Input", "Switch" to "Toggle", "Checkbox" to "Toggle", "Check" to "Toggle",
        "Dropdown" to "Select", "Picker" to "Select", "Radio" to "Chips", "RadioGroup" to "Chips", "Segmented" to "Chips", "SegmentedControl" to "Chips",
        "Counter" to "Stepper", "NumberInput" to "Stepper", "Pad" to "Keypad", "Numpad" to "Keypad", "Countdown" to "Timer", "Stopwatch" to "Timer", "Stars" to "Rating",
        "Cards" to "Flashcards", "Book" to "Story", "Canvas" to "Draw", "Paint" to "Draw", "Sketch" to "Draw", "Scene" to "Game", "Deck" to "Slides", "Presentation" to "Slides", "Slideshow" to "Slides", "Carousel" to "Slides", "Location" to "Map", "Space" to "Spacer", "Separator" to "Divider", "Line" to "Divider",
        "Placeholder" to "Empty", "Tab" to "Tabs", "Btn" to "Button", "IconButton" to "Button", "Link" to "Button",
    )

    fun resolve(name: String): Contract? = byName[name] ?: aliases[name]?.let { byName[it] }
        ?: byName.values.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** Closest known component by edit distance, for typos like "Colum". */
    fun nearest(name: String): Contract? = resolve(name) ?: all.minByOrNull { levenshtein(it.name.lowercase(), name.lowercase()) }
        ?.takeIf { levenshtein(it.name.lowercase(), name.lowercase()) <= maxOf(2, name.length / 3) }

    fun levenshtein(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }
}
