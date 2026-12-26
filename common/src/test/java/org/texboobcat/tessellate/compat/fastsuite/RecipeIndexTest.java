package org.texboobcat.tessellate.compat.fastsuite;

import net.minecraft.SharedConstants;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeIndexTest {

    // Few enough that random recipes share items and match random inputs.
    private static Item[] items;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        items = new Item[] {Items.STICK, Items.DIRT, Items.STONE, Items.IRON_INGOT, Items.OAK_PLANKS,
            Items.PAPER};
    }

    // As a recipe of a mod: takes one item whatever its ingredients say.
    private static final class AnyShapeRecipe extends ShapelessRecipe {
        private final Item needed;

        private AnyShapeRecipe(Item needed) {
            super("", CraftingBookCategory.MISC, new ItemStack(Items.BEDROCK),
                NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.BARRIER)));
            this.needed = needed;
        }

        @Override
        public boolean matches(CraftingInput input, Level level) {
            return input.items().stream().anyMatch(stack -> stack.is(this.needed));
        }
    }

    @Test
    void findsWhatTryingEveryRecipeFinds() {
        Random random = new Random(42);
        int matches = 0;
        for (int round = 0; round < 40; round++) {
            List<RecipeHolder<?>> recipes = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                recipes.add(holder(i, randomRecipe(random)));
            }
            RecipeIndex index = new RecipeIndex(recipes, ingredient -> true);
            for (int i = 0; i < 200; i++) {
                CraftingInput input = randomInput(random);
                List<RecipeHolder<?>> expected = scan(recipes, input);
                matches += expected.size();
                assertEquals(expected, index.all(input, null), () -> "for " + input.items());
                assertEquals(expected.stream().findFirst(), index.first(input, null));
            }
        }
        assertTrue(matches > 1000, "only " + matches + " matches to compare");
    }

    @Test
    void filesRecipesItCanAndTriesTheRest() {
        RecipeHolder<?> planks = holder(0, shapeless(Ingredient.of(Items.OAK_PLANKS)));
        RecipeHolder<?> modded = holder(1, new AnyShapeRecipe(Items.OAK_PLANKS));
        RecipeHolder<?> empty = holder(2, shapeless());
        RecipeIndex index = new RecipeIndex(List.of(modded, planks, empty), ingredient -> true);

        assertEquals(1, index.filedRecipes());
        assertEquals(List.of(modded, planks), index.all(input(Items.OAK_PLANKS), null));
        assertEquals(Optional.of(modded), index.first(input(Items.OAK_PLANKS), null));
    }

    @Test
    void doesNotGoByAnIngredientThatAcceptsMoreThanItLists() {
        Ingredient partial = Ingredient.of(Items.DIRT);
        RecipeHolder<?> alone = holder(0, shapeless(partial));
        RecipeHolder<?> withAnother = holder(1, shapeless(partial,
            Ingredient.of(Items.STICK, Items.STONE)));
        RecipeIndex index = new RecipeIndex(List.of(alone, withAnother),
            ingredient -> ingredient != partial);

        assertEquals(1, index.filedRecipes());
        assertEquals(Optional.of(alone), index.first(input(Items.DIRT), null));
        assertEquals(Optional.of(withAnother), index.first(input(Items.DIRT, Items.STONE), null));
    }

    @Test
    void findsRecipesWithEmptySlots() {
        RecipeHolder<?> ring = holder(0, new ShapedRecipe("", CraftingBookCategory.MISC,
            new ShapedRecipePattern(2, 2, NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.STICK),
                Ingredient.EMPTY, Ingredient.EMPTY, Ingredient.of(Items.DIRT)), Optional.empty()),
            new ItemStack(Items.BEDROCK)));
        RecipeIndex index = new RecipeIndex(List.of(ring), ingredient -> true);

        assertEquals(1, index.filedRecipes());
        CraftingInput diagonal = CraftingInput.of(2, 2, List.of(new ItemStack(Items.STICK),
            ItemStack.EMPTY, ItemStack.EMPTY, new ItemStack(Items.DIRT)));
        assertEquals(Optional.of(ring), index.first(diagonal, null));
        assertEquals(Optional.empty(), index.first(input(Items.STICK, Items.DIRT), null));
    }

    @Test
    void findsCookingRecipes() {
        RecipeHolder<?> stone = holder(0, smelting(Items.STONE));
        RecipeHolder<?> either = holder(1, smelting(Items.DIRT, Items.STONE));
        RecipeIndex index = new RecipeIndex(List.of(stone, either), ingredient -> true);

        assertEquals(2, index.filedRecipes());
        assertEquals(List.of(stone, either),
            index.all(new SingleRecipeInput(new ItemStack(Items.STONE)), null));
        assertEquals(Optional.of(either),
            index.first(new SingleRecipeInput(new ItemStack(Items.DIRT)), null));
        assertEquals(Optional.empty(), index.first(new SingleRecipeInput(ItemStack.EMPTY), null));
    }

    private static Recipe<?> randomRecipe(Random random) {
        int kind = random.nextInt(10);
        if (kind == 0) {
            return new AnyShapeRecipe(items[random.nextInt(items.length)]);
        }
        int width = 1 + random.nextInt(2);
        int height = 1 + random.nextInt(2);
        Ingredient[] ingredients = IntStream.range(0, width * height)
            .mapToObj(i -> kind > 5 && random.nextInt(4) == 0 ? Ingredient.EMPTY : randomIngredient(random))
            .toArray(Ingredient[]::new);
        if (kind <= 5) {
            return shapeless(ingredients);
        }
        return new ShapedRecipe("", CraftingBookCategory.MISC, new ShapedRecipePattern(width, height,
            NonNullList.of(Ingredient.EMPTY, ingredients), Optional.empty()), new ItemStack(Items.BEDROCK));
    }

    private static Ingredient randomIngredient(Random random) {
        return Ingredient.of(random.ints(1 + random.nextInt(3), 0, items.length)
            .mapToObj(i -> new ItemStack(items[i])));
    }

    private static CraftingInput randomInput(Random random) {
        int width = 1 + random.nextInt(2);
        int height = 1 + random.nextInt(2);
        return CraftingInput.of(width, height, IntStream.range(0, width * height)
            .mapToObj(i -> random.nextInt(5) == 0 ? ItemStack.EMPTY
                : new ItemStack(items[random.nextInt(items.length)])).toList());
    }

    private static List<RecipeHolder<?>> scan(Collection<RecipeHolder<?>> recipes, RecipeInput input) {
        List<RecipeHolder<?>> found = new ArrayList<>();
        for (RecipeHolder<?> recipe : recipes) {
            if (matches(recipe.value(), input)) {
                found.add(recipe);
            }
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private static boolean matches(Recipe<?> recipe, RecipeInput input) {
        return ((Recipe<RecipeInput>) recipe).matches(input, null);
    }

    private static CraftingInput input(Item... row) {
        return CraftingInput.of(row.length, 1, List.of(row).stream().map(ItemStack::new).toList());
    }

    private static ShapelessRecipe shapeless(Ingredient... ingredients) {
        return new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.BEDROCK),
            NonNullList.of(Ingredient.EMPTY, ingredients));
    }

    private static SmeltingRecipe smelting(Item... accepted) {
        return new SmeltingRecipe("", CookingBookCategory.MISC, Ingredient.of(accepted),
            new ItemStack(Items.BEDROCK), 0.0F, 200);
    }

    private static RecipeHolder<?> holder(int number, Recipe<?> recipe) {
        return new RecipeHolder<>(ResourceLocation.fromNamespaceAndPath("test", "r" + number), recipe);
    }
}
