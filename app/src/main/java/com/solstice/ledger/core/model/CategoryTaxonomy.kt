package com.solstice.ledger.core.model

/**
 * 一级 / 二级分层收支分类体系：
 * - 分类选择器共用 20 个支出大类、8 个收入大类。
 * - 允许仅选一级大类（categorySecondary = ""），也支持细分到二级；
 * - 平滑兼容旧版扁平分类、历史「其他」数据与 AI 输出别名，零数据丢失。
 */
object CategoryTaxonomy {

    /** 支出：20 个真实高频一级大类 -> 各自二级细类（无「其他」兜底桶） */
    val expenseTree: LinkedHashMap<String, List<String>> = linkedMapOf(
        "餐饮" to listOf("正餐", "外卖", "饮品", "零食", "水果", "买菜"),
        "购物" to listOf("日用", "超市", "家居", "礼物", "百货"),
        "交通" to listOf("地铁公交", "打车", "加油停车", "保养维修", "过路费"),
        "居家" to listOf("房租", "物业", "水电燃气", "家电维修"),
        "娱乐" to listOf("电影演出", "游戏", "影音会员", "聚会", "桌游K歌"),
        "服饰" to listOf("衣服", "鞋包", "配饰", "洗护干洗"),
        "数码" to listOf("手机电脑", "配件外设", "软件订阅", "维修贴膜"),
        "通讯" to listOf("话费流量", "宽带", "云存储", "邮寄快递"),
        "美容" to listOf("护肤彩妆", "理发造型", "美甲护理", "个护清洁"),
        "运动" to listOf("健身房", "器材装备", "球类场馆", "游泳瑜伽"),
        "医疗" to listOf("门诊挂号", "药品", "体检", "医疗保险"),
        "学习" to listOf("书籍", "课程", "考试报名", "学习资料"),
        "社交" to listOf("请客聚餐", "礼金红包", "孝敬长辈", "人情往来"),
        "旅行" to listOf("机票火车", "酒店住宿", "门票游玩", "伴手礼"),
        "宠物" to listOf("宠粮零食", "医疗美容", "日用玩具"),
        "亲子" to listOf("奶粉尿布", "玩具绘本", "早教培训", "母婴用品"),
        "烟酒" to listOf("香烟", "酒水", "茶叶"),
        "办公" to listOf("文具耗材", "打印复印", "效率工具", "差旅垫付"),
        "金融" to listOf("手续费", "利息罚息", "保险理财", "税费"),
        "公益" to listOf("慈善捐款", "助学救助", "环保公益")
    )

    /** 收入：8 个真实高频一级大类 -> 各自二级细类（无「其他」兜底桶） */
    val incomeTree: LinkedHashMap<String, List<String>> = linkedMapOf(
        "工资" to listOf("月薪", "奖金", "补贴", "加班费"),
        "兼职" to listOf("外包项目", "稿费咨询", "副业收入"),
        "理财" to listOf("存款利息", "基金股票", "分红收益"),
        "礼金" to listOf("微信红包", "人情礼金", "压岁钱"),
        "退款" to listOf("购物退款", "消费返现", "保险理赔"),
        "报销" to listOf("差旅报销", "办公报销", "医保报销"),
        "闲置" to listOf("二手出售", "闲鱼回血", "押金退回"),
        "转账" to listOf("亲友转账", "AA收款", "分账回款")
    )

    val expenseCategories: List<String> = expenseTree.keys.toList()
    val incomeCategories: List<String> = incomeTree.keys.toList()

    /** 兼容旧调用方的支出分类别名 */
    val allPrimaries: List<String> get() = expenseCategories

    fun categoriesFor(type: TransactionType): List<String> = when (type) {
        TransactionType.EXPENSE -> expenseCategories
        TransactionType.INCOME -> incomeCategories
    }

    fun subcategoriesFor(primary: String, type: TransactionType): List<String> = when (type) {
        TransactionType.EXPENSE -> expenseTree[primary].orEmpty()
        TransactionType.INCOME -> incomeTree[primary].orEmpty()
    }

    fun isValidSelection(type: TransactionType, primary: String, secondary: String): Boolean =
        primary in categoriesFor(type) && (secondary.isEmpty() || secondary in subcategoriesFor(primary, type))

    private fun fallbackCategory(type: TransactionType): String = when (type) {
        TransactionType.EXPENSE -> "购物"
        TransactionType.INCOME -> "转账"
    }

    /** 旧版扁平分类或常见口语 -> (一级, 二级) 映射 */
    private val legacyExpenseAliases: Map<String, Pair<String, String>> = mapOf(
        "蔬菜" to ("餐饮" to "买菜"),
        "买菜水果" to ("餐饮" to "买菜"),
        "生鲜超市" to ("餐饮" to "买菜"),
        "水果" to ("餐饮" to "水果"),
        "零食" to ("餐饮" to "零食"),
        "饮品" to ("餐饮" to "饮品"),
        "正餐" to ("餐饮" to "正餐"),
        "外卖" to ("餐饮" to "外卖"),
        "日用" to ("购物" to "日用"),
        "礼物" to ("购物" to "礼物"),
        "超市" to ("购物" to "超市"),
        "家居" to ("购物" to "家居"),
        "美妆" to ("美容" to "护肤彩妆"),
        "护肤" to ("美容" to "护肤彩妆"),
        "理发" to ("美容" to "理发造型"),
        "公共交通" to ("交通" to "地铁公交"),
        "地铁" to ("交通" to "地铁公交"),
        "打车" to ("交通" to "打车"),
        "汽车" to ("交通" to "加油停车"),
        "加油停车" to ("交通" to "加油停车"),
        "住房" to ("居家" to "房租"),
        "居住" to ("居家" to "房租"),
        "房租物业" to ("居家" to "房租"),
        "水电燃气" to ("居家" to "水电燃气"),
        "家居维修" to ("居家" to "家电维修"),
        "宽带话费" to ("通讯" to "话费流量"),
        "通讯宽带" to ("通讯" to "宽带"),
        "话费" to ("通讯" to "话费流量"),
        "快递" to ("通讯" to "邮寄快递"),
        "运动健身" to ("运动" to "健身房"),
        "健身" to ("运动" to "健身房"),
        "影音会员" to ("娱乐" to "影音会员"),
        "游戏" to ("娱乐" to "游戏"),
        "聚会游玩" to ("娱乐" to "聚会"),
        "洗护" to ("服饰" to "洗护干洗"),
        "门诊" to ("医疗" to "门诊挂号"),
        "药品" to ("医疗" to "药品"),
        "门诊体检" to ("医疗" to "门诊挂号"),
        "保险" to ("医疗" to "医疗保险"),
        "书籍" to ("学习" to "书籍"),
        "课程订阅" to ("学习" to "课程"),
        "考试" to ("学习" to "考试报名"),
        "文具办公" to ("办公" to "文具耗材"),
        "办公文具" to ("办公" to "文具耗材"),
        "孩子" to ("亲子" to "母婴用品"),
        "长辈" to ("社交" to "孝敬长辈"),
        "请客" to ("社交" to "请客聚餐"),
        "礼金" to ("社交" to "礼金红包"),
        "人情往来" to ("社交" to "人情往来"),
        "火车机票" to ("旅行" to "机票火车"),
        "手续费" to ("金融" to "手续费"),
        "公益捐赠" to ("公益" to "慈善捐款"),
        "未分类" to ("购物" to ""),
        "其他" to ("购物" to ""),
        "其它" to ("购物" to "")
    )

    private val legacyIncomeAliases: Map<String, Pair<String, String>> = mapOf(
        "薪酬" to ("工资" to "月薪"),
        "薪资" to ("工资" to "月薪"),
        "奖金" to ("工资" to "奖金"),
        "外包" to ("兼职" to "外包项目"),
        "稿费" to ("兼职" to "稿费咨询"),
        "副业" to ("兼职" to "副业收入"),
        "收益" to ("理财" to "基金股票"),
        "分红" to ("理财" to "分红收益"),
        "利息" to ("理财" to "存款利息"),
        "红包" to ("礼金" to "微信红包"),
        "返现" to ("退款" to "消费返现"),
        "理赔" to ("退款" to "保险理赔"),
        "二手闲置" to ("闲置" to "二手出售"),
        "未分类" to ("转账" to ""),
        "其他" to ("转账" to ""),
        "其它" to ("转账" to "")
    )

    /**
     * 规范化一/二级分类：
     * - 允许仅一级分类（secondaryRaw 为空时返回 primary to ""）；
     * - 若 secondaryRaw 属于该一级分类下的合法二级，保留精确二级；
     * - 若传入旧版扁平分类（如 "蔬菜" / "住房" / "宽带话费"），自动归入对应 (一级, 二级)。
     */
    fun normalize(
        primaryRaw: String?,
        secondaryRaw: String? = "",
        type: TransactionType = TransactionType.EXPENSE
    ): Pair<String, String> = resolve(primaryRaw, secondaryRaw, type) ?: (fallbackCategory(type) to "")

    // 人工确认的识图草稿不能把缺失分类或旧版占位词当成已选分类。
    fun recognizedCategory(primary: String, secondary: String, type: TransactionType): Pair<String, String>? {
        val explicit = primary.trim().takeUnless { it == "未分类" || it == "其他" || it == "其它" }
        return resolve(explicit, secondary, type)
    }

    private fun resolve(primaryRaw: String?, secondaryRaw: String?, type: TransactionType): Pair<String, String>? {
        val tree = if (type == TransactionType.EXPENSE) expenseTree else incomeTree
        val aliases = if (type == TransactionType.EXPENSE) legacyExpenseAliases else legacyIncomeAliases
        val pClean = primaryRaw?.trim().orEmpty()
        val sClean = secondaryRaw?.trim().orEmpty().let { if (it == "未分类" || it == "其他" || it == "其它") "" else it }

        // 1. primary 本身是合法一级
        if (tree.containsKey(pClean)) {
            val subs = tree.getValue(pClean)
            val resolvedSub = when {
                sClean.isBlank() -> ""
                sClean in subs -> sClean
                else -> aliases[sClean]?.takeIf { it.first == pClean }?.second.orEmpty()
            }
            return pClean to resolvedSub
        }

        // 2. 通过别名反查（优先 primary，再查 secondary）
        aliases[pClean]?.let { (mappedP, mappedS) ->
            val subs = tree[mappedP].orEmpty()
            val resolvedSub = if (sClean in subs) sClean else mappedS
            return mappedP to resolvedSub
        }

        // 3. 若 primaryRaw 其实直接是某个一级下的二级名
        for ((p, subs) in tree) {
            if (pClean in subs) return p to pClean
        }
        if (sClean.isNotBlank()) {
            aliases[sClean]?.let { return it }
            for ((p, subs) in tree) {
                if (sClean in subs) return p to sClean
            }
        }

        return null
    }

    fun promptDescription(type: TransactionType): String {
        val tree = if (type == TransactionType.EXPENSE) expenseTree else incomeTree
        return tree.entries.joinToString("；") { (p, subs) -> "$p(${subs.joinToString("/")})" }
    }

    fun promptDescription(): String =
        "支出：[${promptDescription(TransactionType.EXPENSE)}]；收入：[${promptDescription(TransactionType.INCOME)}]"
}
