package com.example.wardrobe

import com.example.wardrobe.data.CategoryCatalog
import org.junit.Assert.*
import org.junit.Test

class CategoryCatalogTest {

    @Test fun partGroupsCoverAllCandidatesExactlyOnce() {
        CategoryCatalog.categories.forEach { category ->
            val groups = CategoryCatalog.partGroupsFor(category)
            val names = groups.flatMap { it.names }
            assertEquals(CategoryCatalog.partsFor(category).toSet(), names.toSet())
            assertEquals(names.size, names.distinct().size)
            assertTrue(groups.all { it.names.isNotEmpty() })
        }
    }

    @Test fun partGroupsKeepCustomAndPreviouslySelectedNamesWithoutMutatingInput() {
        val extra = mutableListOf("自定义袖带", "JSK", "自定义袖带", "", "  ", "吊带 ")
        val before = extra.toList()
        val groups = CategoryCatalog.partGroupsFor("汉服", extra)
        val names = groups.flatMap { it.names }
        assertEquals(before, extra)
        assertEquals(1, names.count { it == "自定义袖带" })
        assertTrue(names.containsAll(listOf("JSK", "吊带 ")))
        assertTrue(names.none { it.isBlank() })
        assertEquals(groups, CategoryCatalog.partGroupsFor("汉服", extra))
    }

    @Test fun shoesAndBagsShowCustomGroupWithoutInventedBuiltIns() {
        listOf("绣花鞋", "Lo鞋", "玩偶包").forEach { category ->
            val groups = CategoryCatalog.partGroupsFor(category, listOf("鞋扣", "挂件"))
            assertEquals(listOf("其他 / 自定义"), groups.map { it.title })
            assertEquals(listOf("鞋扣", "挂件"), groups.single().names)
            assertTrue(CategoryCatalog.partCombinationsFor(category).isEmpty())
        }
    }

    @Test fun everyQuickCombinationUsesOnlyItsWardrobeTypeCandidates() {
        CategoryCatalog.categories.forEach { category ->
            val allowed = CategoryCatalog.partsFor(category)
            val combinations = CategoryCatalog.partCombinationsFor(category)
            assertEquals(combinations.size, combinations.map { it.title }.distinct().size)
            combinations.forEach { combination ->
                assertTrue(combination.names.size >= 2)
                assertTrue(allowed.containsAll(combination.names))
                assertEquals(combination.names.size, combination.names.distinct().size)
            }
        }
    }

    @Test fun quickCombinationsRemainTypeSpecific() {
        val hanfu = CategoryCatalog.partCombinationsFor("汉服").flatMap { it.names }
        val lolita = CategoryCatalog.partCombinationsFor("Lolita").flatMap { it.names }
        assertTrue(hanfu.contains("马面裙"))
        assertFalse(hanfu.contains("JSK"))
        assertTrue(lolita.contains("JSK"))
        assertFalse(lolita.contains("马面裙"))
        assertEquals(CategoryCatalog.partCombinationsFor("汉服"), CategoryCatalog.partCombinationsFor("汉元素"))
        assertTrue(CategoryCatalog.partCombinationsFor("旧分类").isEmpty())
    }
    @Test fun onlyTheElevenSupportedWardrobeTypesAreAccepted() {
        assertEquals(11, CategoryCatalog.categories.size)
        CategoryCatalog.categories.forEach { assertTrue(CategoryCatalog.isWardrobeType(it)) }
        listOf("", "混装", "自定义分类", "汉服 ", "lolita").forEach {
            assertFalse(CategoryCatalog.isWardrobeType(it))
        }
    }

    @Test fun hanfuAndHanElementsShareClothingPartsWithoutLolitaOrDollParts() {
        val choices = CategoryCatalog.partsFor("汉服")
        assertEquals(choices, CategoryCatalog.partsFor("汉元素"))
        assertTrue(choices.containsAll(listOf("吊带", "马面裙", "三涧裙", "内大袖", "披帛", "腰带", "其他")))
        assertFalse(choices.any { it in listOf("JSK", "OP", "KC", "娃头", "假发") })
    }

    @Test fun lolitaIncludesOutfitAccessoriesButNotHanfuOrDollParts() {
        val choices = CategoryCatalog.partsFor("Lolita")
        assertTrue(choices.containsAll(listOf("JSK", "OP", "SP", "SK", "花嫁", "托胸", "衬衫", "裙撑", "披肩", "斗篷")))
        assertTrue(choices.containsAll(CategoryCatalog.accessoryTypes))
        assertEquals(1, choices.count { it == "其他" })
        assertFalse(choices.any { it in listOf("马面裙", "道袍", "娃头", "娃体") })
    }

    @Test fun accessoryAndInnerwearChoicesRemainRelevantToTheirType() {
        assertEquals(CategoryCatalog.accessoryTypes, CategoryCatalog.partsFor("小物"))
        val inner = CategoryCatalog.partsFor("内搭")
        assertTrue(inner.containsAll(listOf("吊带", "上衣", "短衫", "抹胸", "主腰", "衬衫", "裤", "裙撑", "其他")))
        assertFalse(inner.any { it in listOf("OP", "马面裙", "KC", "娃体") })
    }

    @Test fun dollsAndDollAccessoriesDoNotOfferHumanClothingParts() {
        val dolls = CategoryCatalog.partsFor("娃娃")
        val accessories = CategoryCatalog.partsFor("娃用配件")
        assertTrue(dolls.containsAll(listOf("娃头", "娃体", "假发", "眼珠", "娃衣", "娃鞋", "其他")))
        assertTrue(accessories.containsAll(listOf("假发", "眼珠", "娃衣", "娃鞋", "其他")))
        assertFalse(accessories.any { it in listOf("娃头", "娃体") })
        assertFalse((dolls + accessories).any { it in listOf("短衫", "马面裙", "JSK") })
    }

    @Test fun shoesBagsAndUnsupportedLegacyTypesRequireCustomParts() {
        listOf("绣花鞋", "Lo鞋", "玩偶包", "", "混装", "旧自定义").forEach {
            assertTrue(CategoryCatalog.partsFor(it).isEmpty())
        }
    }

    @Test fun otherKeepsEveryExistingChoiceAndAllCandidateListsAreUnique() {
        val other = CategoryCatalog.partsFor("其他")
        assertTrue(other.containsAll(CategoryCatalog.parts))
        assertTrue(other.containsAll(CategoryCatalog.accessoryTypes))
        CategoryCatalog.categories.forEach { category ->
            val choices = CategoryCatalog.partsFor(category)
            assertEquals(choices.size, choices.distinct().size)
            assertTrue(choices.all { it.isNotBlank() })
        }
    }
}
