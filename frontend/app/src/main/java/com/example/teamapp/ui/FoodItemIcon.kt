package com.example.teamapp.ui

import androidx.annotation.DrawableRes
import com.example.teamapp.R

/** Names found in the stock list, in both supported interface languages. */
internal enum class FoodItemIcon(
    val id: String,
    @get:DrawableRes val drawable: Int,
    private val chinese: String,
    private val english: String,
) {
    Apple("apple", R.drawable.ic_item_apple, "苹果|蘋果", "apples"),
    Pear("pear", R.drawable.ic_item_food_pear, "梨|西洋梨|雪梨|香梨|水梨|鸭梨|鴨梨|啤梨", "pears"),
    Banana("banana", R.drawable.ic_item_banana, "香蕉|芭蕉", "bananas|plantain|plantains"),
    Orange("orange", R.drawable.ic_item_food_orange, "橙|橙子|脐橙|臍橙|橘子|桔子|柑橘|柚子",
        "oranges|mandarin|mandarins|tangerine|tangerines|clementine|pomelo|grapefruit|orange slice|orange slices"),
    Lemon("lemon", R.drawable.ic_item_food_lemon, "柠檬|檸檬|青柠|青檸|莱姆|萊姆", "lemons|lime|limes"),
    Grapes("grapes", R.drawable.ic_item_food_grapes, "葡萄|提子|葡萄干|葡萄乾", "grape|raisins|sultanas"),
    Strawberry("strawberry", R.drawable.ic_item_food_strawberry, "草莓", "strawberries"),
    Blueberry("blueberry", R.drawable.ic_item_food_blueberry, "蓝莓|藍莓|桑葚|桑椹|黑莓|树莓|樹莓|覆盆子",
        "blueberries|blackberry|blackberries|raspberry|raspberries|mulberry|mulberries|berry|berries"),
    Watermelon("watermelon", R.drawable.ic_item_food_watermelon, "西瓜|蜜瓜|甜瓜|哈密瓜",
        "watermelons|melon|melons|cantaloupe|honeydew"),
    Peach("peach", R.drawable.ic_item_food_peach, "桃|桃子|油桃|李子|杏|杏子", "peaches|nectarine|plum|apricot"),
    Pineapple("pineapple", R.drawable.ic_item_food_pineapple, "菠萝|菠蘿|凤梨|鳳梨", "pineapples"),
    Mango("mango", R.drawable.ic_item_food_mango, "芒果", "mangos|mangoes"),
    Kiwi("kiwi", R.drawable.ic_item_food_kiwi, "猕猴桃|獼猴桃|奇异果|奇異果", "kiwis|kiwifruit|kiwi fruit"),
    Avocado("avocado", R.drawable.ic_item_food_avocado, "牛油果|鳄梨|鱷梨", "avocados"),
    Cherry("cherry", R.drawable.ic_item_food_cherry, "樱桃|櫻桃|车厘子|車厘子", "cherries"),
    Coconut("coconut", R.drawable.ic_item_food_coconut, "椰子", "coconuts"),
    Fruit("fruit", R.drawable.ic_item_apple, "水果|鲜果|鮮果|果干|果乾", "fruits|dried fruit|mixed fruit"),

    Carrot("carrot", R.drawable.ic_item_food_carrot, "胡萝卜|胡蘿蔔|红萝卜|紅蘿蔔|甘笋|甘筍|白萝卜|白蘿蔔",
        "carrots|radish|radishes|daikon"),
    Tomato("tomato", R.drawable.ic_item_food_tomato, "番茄|西红柿|西紅柿|圣女果|聖女果", "tomatoes"),
    Potato("potato", R.drawable.ic_item_food_potato, "土豆|马铃薯|馬鈴薯|洋芋", "potatoes"),
    SweetPotato("sweet-potato", R.drawable.ic_item_food_sweet_potato, "红薯|紅薯|番薯|地瓜|紫薯|山芋|芋头|芋頭",
        "sweet potatoes|yam|yams|taro"),
    Onion("onion", R.drawable.ic_item_food_onion, "洋葱|洋蔥|红葱头|紅蔥頭|葱|蔥", "onions|shallot|shallots|scallion|scallions"),
    Garlic("garlic", R.drawable.ic_item_food_garlic, "大蒜|蒜头|蒜頭|蒜瓣", "garlic cloves"),
    Broccoli("broccoli", R.drawable.ic_item_food_broccoli, "西兰花|西蘭花|花椰菜|菜花", "broccolini|cauliflower"),
    Cabbage("cabbage", R.drawable.ic_item_food_cabbage, "白菜|卷心菜|包菜|圆白菜|圓白菜|甘蓝|甘藍|娃娃菜",
        "cabbages|napa|bok choy|pak choi|kale"),
    Lettuce("lettuce", R.drawable.ic_item_food_lettuce, "生菜|莴苣|萵苣|罗马生菜|羅馬生菜", "lettuces|romaine"),
    Cucumber("cucumber", R.drawable.ic_item_food_cucumber, "黄瓜|黃瓜|青瓜|西葫芦|西葫蘆", "cucumbers|zucchini|courgette"),
    Mushroom("mushroom", R.drawable.ic_item_food_mushroom, "蘑菇|菌菇|香菇|平菇|金针菇|金針菇|杏鲍菇|杏鮑菇|木耳",
        "mushrooms|shiitake|enoki|button mushrooms"),
    Corn("corn", R.drawable.ic_item_food_corn, "玉米|苞米|粟米", "sweetcorn|sweet corn|corn kernels|corn on the cob"),
    BellPepper("bell-pepper", R.drawable.ic_item_food_bell_pepper, "青椒|彩椒|甜椒|灯笼椒|燈籠椒",
        "bell peppers|sweet pepper|sweet peppers|capsicum"),
    ChiliPepper("chili-pepper", R.drawable.ic_item_food_chili_pepper, "辣椒|小米椒|朝天椒",
        "chili peppers|chili|chilli|chillies|jalapeno|jalapeño"),
    Eggplant("eggplant", R.drawable.ic_item_food_eggplant, "茄子", "eggplants|aubergine|aubergines"),
    Pumpkin("pumpkin", R.drawable.ic_item_food_pumpkin, "南瓜|金瓜|冬瓜|丝瓜|絲瓜", "pumpkins|squash|gourd"),
    Salad("salad", R.drawable.ic_item_food_salad, "沙拉|色拉|沙律", "salads|coleslaw"),
    Vegetable("vegetable", R.drawable.ic_item_food_leaf, "蔬菜|青菜|菜心|菠菜|油麦菜|油麥菜|芹菜|韭菜|空心菜|香菜|薄荷|罗勒|羅勒|姜|薑",
        "vegetables|veggie|veggies|greens|spinach|celery|chives|cilantro|coriander|parsley|basil|mint|ginger|mixed veg"),

    Rice("rice", R.drawable.ic_item_food_rice_bowl, "米|大米|糙米|糯米|白米|米饭|米飯|白饭|白飯|炒饭|炒飯|粥",
        "rice bowl|white rice|brown rice|sticky rice|fried rice|congee|risotto"),
    Noodles("noodles", R.drawable.ic_item_food_noodles, "面条|麵條|挂面|掛麵|面线|麵線|米粉|河粉|粉丝|粉絲|乌冬面|烏冬麵",
        "noodle|udon|soba|vermicelli|rice sticks|rice vermicelli"),
    Ramen("ramen", R.drawable.ic_item_food_ramen_bowl, "泡面|泡麵|方便面|方便麵|拉面|拉麵|汤面|湯麵", "instant noodle|instant noodles"),
    Pasta("pasta", R.drawable.ic_item_food_spaghetti, "意面|意麵|意粉|意大利面|義大利麵|通心粉",
        "spaghetti|macaroni|penne|fettuccine|linguine"),
    Bread("bread", R.drawable.ic_item_food_bread, "面包|麵包|法棍|可颂|可頌|贝果|貝果|馒头|饅頭",
        "breads|baguette|baguettes|bun|buns|rolls|croissant|croissants|bagel|bagels|sourdough"),
    Toast("toast", R.drawable.ic_item_food_toast, "吐司|土司|面包片|麵包片", "sliced bread"),
    Wheat("wheat", R.drawable.ic_item_food_wheat, "小麦|小麥|面粉|麵粉|中筋粉|高筋粉|低筋粉|杂粮|雜糧",
        "flour|bread flour|flours|whole grain|grain|grains|barley|rye|millet|quinoa"),
    Oats("oats", R.drawable.ic_item_food_oats, "燕麦|燕麥|燕麦片|燕麥片", "oat|oatmeal|rolled oats"),
    Cereal("cereal", R.drawable.ic_item_food_cereal, "麦片|麥片|谷物脆|穀物脆", "cereals|granola|muesli|corn flakes|cornflakes"),

    Egg("egg", R.drawable.ic_item_food_egg, "蛋|鸡蛋|雞蛋|鸭蛋|鴨蛋|鹅蛋|鵝蛋|鹌鹑蛋|鵪鶉蛋|皮蛋|咸蛋|鹹蛋", "eggs"),
    Milk("milk", R.drawable.ic_item_milk, "奶|牛奶|羊奶|奶粉|炼乳|煉乳|豆奶|豆浆|豆漿|燕麦奶|燕麥奶|椰奶",
        "milk carton|milk powder|condensed milk|cream|whipping cream|soymilk|plant milk"),
    Cheese("cheese", R.drawable.ic_item_food_cheese, "奶酪|芝士|乳酪|起司|干酪|乾酪",
        "cheeses|cheddar|mozzarella|parmesan|ricotta|gouda|feta"),
    Yogurt("yogurt", R.drawable.ic_item_food_yogurt, "酸奶|酸乳|优格|優格|优酪乳|優酪乳", "yoghurts|yoghurt|yogurts|kefir"),
    Butter("butter", R.drawable.ic_item_food_butter, "黄油|黃油|牛油|奶油", "margarine|ghee"),

    Steak("steak", R.drawable.ic_item_food_steak, "肉|牛排|牛肉|猪肉|豬肉|羊肉|排骨|五花肉|里脊|肉末|肉馅|肉餡",
        "steaks|beef|pork|lamb|mutton|veal|meat|mince|ribs|pork belly|pork chops|ground beef"),
    Bacon("bacon", R.drawable.ic_item_food_bacon, "培根|烟肉|煙肉|腊肉|臘肉", "rashers"),
    Ham("ham", R.drawable.ic_item_food_ham, "火腿", "hams|prosciutto"),
    Chicken("chicken", R.drawable.ic_item_food_chicken_leg, "鸡|雞|鸡肉|雞肉|鸡胸|雞胸|鸡翅|雞翅|鸡腿|雞腿|鸭肉|鴨肉|火鸡|火雞",
        "chicken leg|chicken legs|chicken breast|chicken breasts|chicken wings|drumstick|drumsticks|duck|turkey|poultry"),
    Sausage("sausage", R.drawable.ic_item_food_sausage, "香肠|香腸|腊肠|臘腸|火腿肠|火腿腸|热狗|熱狗", "sausages|salami|hot dog|hot dogs|chorizo"),
    Fish("fish", R.drawable.ic_item_food_fish, "鱼|魚|鱼片|魚片|三文鱼|三文魚|鲑鱼|鮭魚|金枪鱼|金槍魚|带鱼|帶魚|鳕鱼|鱈魚",
        "fishes|fish fillet|fish fillets|salmon|tuna|cod|trout|tilapia|sea bass|sardine|sardines|mackerel|anchovies"),
    Shrimp("shrimp", R.drawable.ic_item_food_shrimp, "虾|蝦|虾仁|蝦仁|大虾|大蝦", "shrimps|prawn|prawns"),
    Crab("crab", R.drawable.ic_item_food_crab, "蟹|螃蟹|蟹肉|蟹棒", "crabs|crab sticks"),
    Squid("squid", R.drawable.ic_item_food_squid, "鱿鱼|魷魚|墨鱼|墨魚|乌贼|烏賊", "calamari|cuttlefish"),
    Octopus("octopus", R.drawable.ic_item_food_octopus, "章鱼|章魚|八爪鱼|八爪魚", "octopuses"),
    Lobster("lobster", R.drawable.ic_item_food_lobster, "龙虾|龍蝦|小龙虾|小龍蝦", "lobsters|crayfish|crawfish"),
    Clam("clam", R.drawable.ic_item_food_clam, "蛤|蛤蜊|花蛤|花甲|蚬|蜆|牡蛎|牡蠣|生蚝|生蠔|扇贝|扇貝|青口|海鲜|海鮮",
        "clams|oyster|oysters|scallop|scallops|mussel|mussels|shellfish|seafood"),
    Soybean("soybean", R.drawable.ic_item_food_soybean, "豆|大豆|黄豆|黃豆|豌豆|毛豆|红豆|紅豆|绿豆|綠豆|鹰嘴豆|鷹嘴豆|扁豆|豆腐|豆干|豆乾|腐竹",
        "soybeans|soy bean|soy beans|edamame|bean|beans|peas|pea|lentil|lentils|chickpea|chickpeas|tofu|tempeh"),
    Nut("nut", R.drawable.ic_item_food_nut, "坚果|堅果|杏仁|扁桃仁|核桃|腰果|松子|开心果|開心果|榛子|板栗",
        "nuts|almond|almonds|walnut|walnuts|cashew|cashews|pistachio|pistachios|hazelnut|hazelnuts"),
    Peanut("peanut", R.drawable.ic_item_food_peanut, "花生|落花生", "peanuts"),

    Oil("olive-oil", R.drawable.ic_item_food_olive_oil, "食用油|橄榄油|橄欖油|花生油|菜籽油|芝麻油|香油|玉米油|大豆油",
        "cooking oil|vegetable oil|sesame oil|peanut oil|canola oil|avocado oil|sunflower oil"),
    SoySauce("soy-sauce", R.drawable.ic_item_food_soy_sauce, "酱油|醬油|生抽|老抽|蒸鱼豉油|蒸魚豉油", "tamari"),
    Ketchup("ketchup", R.drawable.ic_item_food_ketchup, "番茄酱|番茄醬|番茄沙司", "catsup|tomato ketchup|tomato sauce"),
    Sauce("sauce", R.drawable.ic_item_food_sauce_bottle, "酱|醬|蘸汁|肉汁|辣酱|辣醬|醋|蚝油|蠔油|料酒|蛋黄酱|蛋黃醬|沙拉酱|沙拉醬|花生酱|花生醬",
        "sauces|gravy|vinegar|oyster sauce|cooking wine|mayonnaise|mayo|mustard|dressing|peanut butter"),
    Salt("salt", R.drawable.ic_item_food_salt_pepper, "盐|鹽|食盐|食鹽|胡椒|孜然|香料|五香粉|鸡精|雞精|味精",
        "pepper|black pepper|white pepper|peppercorns|spice|spices|seasoning|cumin|msg"),
    Honey("honey", R.drawable.ic_item_food_honey_jar, "蜂蜜", "honey jar"),
    Jam("jam", R.drawable.ic_item_food_jam_jar, "果酱|果醬|果泥", "jams|marmalade|fruit preserves"),
    Jar("jar", R.drawable.ic_item_food_jar, "糖|白砂糖|冰糖|红糖|紅糖|糖浆|糖漿|食物罐头|食物罐頭|罐头|罐頭",
        "sugar|rock sugar|brown sugar|syrup|maple syrup|canned food"),

    Water("water", R.drawable.ic_item_food_water_bottle, "水|矿泉水|礦泉水|饮用水|飲用水|苏打水|蘇打水",
        "mineral water|seltzer|bottled water|sparkling water|water bottle"),
    Juice("juice", R.drawable.ic_item_food_juice, "汁|果汁|蔬菜汁|橙汁|葡萄汁|椰汁|椰子水|汽水|可乐|可樂|果昔",
        "juices|smoothie|smoothies|soda|soft drink|soft drinks|cola|lemonade|coconut water"),
    Coffee("coffee", R.drawable.ic_item_food_coffee, "咖啡|咖啡豆|咖啡粉|拿铁|拿鐵|卡布奇诺|卡布奇諾",
        "coffees|coffee beans|espresso|latte|cappuccino|americano"),
    Tea("tea", R.drawable.ic_item_food_tea_cup, "茶|茶叶|茶葉|茶包|奶茶|抹茶|乌龙|烏龍",
        "teas|tea bags|teabags|matcha|oolong|chai|boba"),
    Beer("beer", R.drawable.ic_item_food_beer, "啤酒", "beers|ale|lager"),
    Wine("wine", R.drawable.ic_item_food_wine, "酒|红酒|紅酒|葡萄酒|白酒|米酒|黄酒|黃酒|清酒",
        "wines|sake|spirits|whisky|whiskey|cider"),

    Cookie("cookie", R.drawable.ic_item_food_cookie, "饼干|餅乾|曲奇|威化|苏打饼|蘇打餅", "cookies|biscuit|biscuits|cracker|crackers|wafer|wafers"),
    Cake("cake", R.drawable.ic_item_food_cake, "蛋糕|点心|點心|月饼|月餅|糕点|糕點|布朗尼",
        "cakes|cheesecake|cupcake|cupcakes|brownie|brownies|pastry|pastries|moon cake|moon cakes|mooncake|mooncakes"),
    IceCream("ice-cream", R.drawable.ic_item_food_ice_cream, "冰淇淋|冰激凌|雪糕|冰棍|棒冰", "ice creams|gelato|sorbet|popsicle|popsicles"),
    Candy("candy", R.drawable.ic_item_food_candy, "糖果|软糖|軟糖|硬糖|口香糖|奶糖",
        "candies|sweets|gummies|chewing gum"),
    Chocolate("chocolate", R.drawable.ic_item_food_chocolate_bar, "巧克力|朱古力|可可粉", "chocolates|chocolate bar|cocoa|cocoa powder"),
    Popcorn("popcorn", R.drawable.ic_item_food_popcorn, "爆米花|零食|小吃", "snack|snacks"),
    Dumpling("dumpling", R.drawable.ic_item_food_dumpling, "饺子|餃子|水饺|水餃|锅贴|鍋貼|馄饨|餛飩|云吞|雲吞|包子|烧卖|燒賣",
        "dumplings|wonton|wontons|gyoza|bao|baozi|dim sum|potstickers"),
    Sandwich("sandwich", R.drawable.ic_item_food_sandwich, "三明治|三文治", "sandwiches|panini"),
    Burger("burger", R.drawable.ic_item_food_burger, "汉堡|漢堡|汉堡包|漢堡包", "burgers|hamburger|hamburgers|cheeseburger"),
    Pizza("pizza", R.drawable.ic_item_food_pizza, "披萨|披薩|比萨|比薩", "pizzas|pizza slice|pizza slices"),
    Fries("fries", R.drawable.ic_item_food_fries, "薯条|薯條|薯片", "french fries|potato chips|chips|crisps"),
    Soup("soup", R.drawable.ic_item_food_soup, "汤|湯|浓汤|濃湯|高汤|高湯|火锅|火鍋", "soups|broth|stock cubes|hot pot"),
    Food("food", R.drawable.ic_item_food_bowl, "食品|食物|便当|便當|速食|熟食|预制菜|預製菜", "foods|meal|meals|ready meal|ready meals|leftovers");

    companion object {
        private val packageSize = Regex("""\s*\d+(?: \d+)?\s*(?:kg|g|mg|ml|l|oz|lb|克|千克|斤|毫升|升|个|個|枚|袋|盒|瓶|包)$""")

        private val byName = buildMap<String, FoodItemIcon> {
            for (icon in FoodItemIcon.entries) {
                for (alias in listOf(icon.id) + icon.chinese.split('|') + icon.english.split('|')) {
                    val name = normalizeItemIconName(alias)
                    val previous = put(name, icon)
                    check(name.isNotEmpty() && (previous == null || previous == icon)) { "Ambiguous food icon: $alias" }
                }
            }
        }

        private val suffixes = byName.entries.sortedByDescending { it.key.length }.map { (name, icon) ->
            // Match full English words. Chinese names can attach directly to a variety or brand name.
            val suffix = if (name.first() in '\u3400'..'\u9fff') name else " $name"
            suffix to icon
        }

        fun find(itemName: String): FoodItemIcon? {
            val name = normalizeItemIconName(itemName).replace(packageSize, "").trimEnd()
            return byName[name] ?: suffixes.firstOrNull { (suffix, _) -> name.endsWith(suffix) }?.second
        }
    }
}
