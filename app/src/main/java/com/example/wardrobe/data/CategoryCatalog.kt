package com.example.wardrobe.data

object CategoryCatalog {
    val categories = listOf("汉服", "汉元素", "Lolita", "绣花鞋", "Lo鞋", "玩偶包", "内搭", "小物", "娃娃", "娃用配件", "其他")
    val entryStatuses = listOf("已拥有", "待入定", "待补尾款", "待发货", "待收货")
    val accessoryTypes = listOf("KC", "BNT", "边夹", "发带", "发箍", "发簪", "胸针", "颈饰", "手袖", "接袖", "袜子", "腰链", "项链", "拖尾", "其他")
    val statuses = listOf("待入定", "待发货", "待收货", "已拥有", "已取消")
    val parts = listOf("吊带", "对襟", "交领", "上衣", "短衫", "长衫", "袄", "短袄", "长袄", "裙", "齐腰裙", "齐胸裙", "马面裙", "百褶裙", "褶裙", "间色裙", "旋裙", "三涧裙", "破裙", "两片裙", "裤", "褙子", "比甲", "半臂", "披风", "斗篷", "大袖衫", "内大袖", "外大袖", "圆领袍", "道袍", "直身", "贴里", "曳撒", "披帛", "云肩", "霞帔", "抹胸", "主腰", "腰带", "JSK", "OP", "SP", "SK", "花嫁", "托胸", "衬衫", "裙撑", "披肩", "娃头", "娃体", "假发", "眼珠", "娃衣", "娃鞋", "其他")
    val hanfuForms = parts.takeWhile { it != "JSK" }
    val sizes = listOf("XS", "S", "M", "L", "XL", "XXL", "均码", "定制")
    val dynasties = listOf("商", "周", "战国", "秦", "两汉", "魏晋", "南北朝", "隋", "唐", "宋", "明")
    val lolitaTypes = listOf("JSK", "OP", "SP", "SK", "托胸")

    fun isWardrobeType(category: String): Boolean = category in categories
    fun partsFor(category: String): List<String> = when (category) {
        "汉服", "汉元素" -> hanfuForms + "其他"
        "Lolita" -> (listOf("JSK", "OP", "SP", "SK", "花嫁", "托胸", "衬衫", "裙撑", "披肩", "斗篷") + accessoryTypes + "其他").distinct()
        "内搭" -> listOf("吊带", "上衣", "短衫", "抹胸", "主腰", "衬衫", "裤", "裙撑", "其他")
        "小物" -> accessoryTypes
        "娃娃" -> listOf("娃头", "娃体", "假发", "眼珠", "娃衣", "娃鞋", "其他")
        "娃用配件" -> listOf("假发", "眼珠", "娃衣", "娃鞋", "其他")
        "绣花鞋", "Lo鞋", "玩偶包" -> emptyList()
        "其他" -> (parts + accessoryTypes).distinct()
        else -> emptyList()
    }
    data class PartGroup(val title: String, val names: List<String>)

    fun partGroupsFor(category: String, extraNames: List<String> = emptyList()): List<PartGroup> {
        val remaining = (partsFor(category) + extraNames).filter { it.isNotBlank() }.distinct().toMutableList()
        val groups = listOf(
            PartGroup("上装", listOf("吊带", "对襟", "交领", "上衣", "短衫", "长衫", "袄", "短袄", "长袄", "半臂", "抹胸", "主腰", "衬衫")),
            PartGroup("裙装 / 下装", listOf("裙", "齐腰裙", "齐胸裙", "马面裙", "百褶裙", "褶裙", "间色裙", "旋裙", "三涧裙", "破裙", "两片裙", "裤", "JSK", "OP", "SP", "SK", "花嫁", "托胸", "裙撑")),
            PartGroup("外搭 / 袍服", listOf("褙子", "比甲", "披风", "斗篷", "大袖衫", "内大袖", "外大袖", "圆领袍", "道袍", "直身", "贴里", "曳撒", "披肩")),
            PartGroup("配饰", listOf("披帛", "云肩", "霞帔", "腰带") + accessoryTypes.filter { it != "其他" }),
            PartGroup("娃娃 / 娃用", listOf("娃头", "娃体", "假发", "眼珠", "娃衣", "娃鞋"))
        )
        val result = groups.mapNotNull { group ->
            val names = remaining.filter { it in group.names }
            remaining.removeAll(names.toSet())
            names.takeIf { it.isNotEmpty() }?.let { PartGroup(group.title, it) }
        }.toMutableList()
        if (remaining.isNotEmpty()) result.add(PartGroup("其他 / 自定义", remaining.toList()))
        return result
    }

    fun partCombinationsFor(category: String): List<PartGroup> = when (category) {
        "汉服", "汉元素" -> listOf(
            PartGroup("齐腰搭配", listOf("吊带", "对襟", "齐腰裙")),
            PartGroup("齐胸搭配", listOf("短衫", "齐胸裙", "披帛")),
            PartGroup("马面裙搭配", listOf("长衫", "马面裙"))
        )
        "Lolita" -> listOf(
            PartGroup("JSK 搭配", listOf("JSK", "衬衫", "裙撑")),
            PartGroup("OP 搭配", listOf("OP", "裙撑", "KC")),
            PartGroup("SK 搭配", listOf("SK", "衬衫", "裙撑"))
        )
        "内搭" -> listOf(PartGroup("基础内搭", listOf("吊带", "裤")))
        "小物" -> listOf(PartGroup("头饰搭配", listOf("KC", "边夹")))
        "娃娃" -> listOf(
            PartGroup("娃娃本体", listOf("娃头", "娃体")),
            PartGroup("娃娃穿搭", listOf("假发", "眼珠", "娃衣", "娃鞋"))
        )
        "娃用配件" -> listOf(PartGroup("娃用搭配", listOf("假发", "眼珠", "娃衣", "娃鞋")))
        else -> emptyList()
    }

    fun attributeNames(category: String): List<String> = when {
        category == "汉服" || category == "汉元素" -> listOf("朝代参考", "领型", "襟式", "袖型", "袖长", "裙腰位置", "摆围（米）", "裙长（厘米）", "面料", "工艺")
        category == "Lolita" -> listOf("类型", "风格", "裙长（厘米）", "面料", "工艺")
        category == "小物" -> listOf("小物类型", "款式", "材质", "尺寸备注")
        category.contains("娃娃") -> listOf("娃社／作者", "娃型", "比例", "身高（厘米）", "肤色", "体型", "妆面", "出生／到家日期")
        category.startsWith("娃") -> listOf("适配娃娃", "适配尺寸", "款式", "材质")
        category.contains("鞋") -> listOf("鞋码", "跟高（厘米）", "鞋型", "材质")
        category.contains("包") -> listOf("尺寸", "材质", "款式")
        else -> listOf("款式", "材质", "尺寸备注")
    }
    fun suggestions(field: String): List<String> = when (field) {
        "朝代参考" -> dynasties
        "单品形制" -> hanfuForms
        "类型" -> lolitaTypes
        "小物类型" -> accessoryTypes
        "领型" -> listOf("交领", "直领", "圆领", "方领", "立领", "坦领", "其他")
        "襟式" -> listOf("对襟", "斜襟", "其他")
        "袖型" -> listOf("窄袖", "宽袖", "大袖", "琵琶袖", "直袖", "其他")
        "袖长" -> listOf("长袖", "半袖", "无袖")
        "裙腰位置" -> listOf("齐腰", "高腰", "齐胸", "其他")
        "摆围（米）" -> listOf("3", "4.5", "6", "9", "12")
        "风格" -> listOf("甜美", "古典（Cla）", "哥特", "中华风", "帝政风", "芭蕾风", "其他")
        else -> emptyList()
    }
}
