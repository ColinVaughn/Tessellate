package org.texboobcat.tessellate.compat.fastsuite;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.BlastingRecipe;
import net.minecraft.world.item.crafting.CampfireCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.SmokingRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * Files each recipe under the items of one ingredient that it cannot do without, so that a lookup
 * tries only recipes that can match. A recipe for which that cannot be known is tried every time.
 *
 * Gives the same recipes in the same order as trying the whole list. Immutable, so regions can
 * share it.
 */
public final class RecipeIndex {

    // Those that match only if each of their ingredients that is not empty accepts an item of the
    // input. A subclass can do as it likes.
    private static final Set<Class<?>> NEEDS_ITS_INGREDIENTS = Set.of(
        ShapedRecipe.class, ShapelessRecipe.class, SmeltingRecipe.class, BlastingRecipe.class,
        SmokingRecipe.class, CampfireCookingRecipe.class, StonecutterRecipe.class);

    private static final int NONE = Integer.MAX_VALUE;

    private final RecipeHolder<?>[] recipes;
    // Positions in recipes, ascending.
    private final Map<Item, int[]> byItem = new Reference2ObjectOpenHashMap<>();
    private final int[] alwaysTried;

    /** @param listsAllItems whether {@link Ingredient#getItems} has every item the ingredient accepts */
    public RecipeIndex(Collection<? extends RecipeHolder<?>> recipes,
                       Predicate<Ingredient> listsAllItems) {
        this.recipes = recipes.toArray(RecipeHolder<?>[]::new);
        Map<Item, IntArrayList> filed = new Reference2ObjectOpenHashMap<>();
        IntArrayList unfiled = new IntArrayList();
        for (int i = 0; i < this.recipes.length; i++) {
            Set<Item> items = fewestNeededItems(this.recipes[i].value(), listsAllItems);
            if (items == null) {
                unfiled.add(i);
                continue;
            }
            for (Item item : items) {
                filed.computeIfAbsent(item, key -> new IntArrayList()).add(i);
            }
        }
        filed.forEach((item, positions) -> this.byItem.put(item, positions.toIntArray()));
        this.alwaysTried = unfiled.toIntArray();
    }

    // The items of the ingredient that accepts the fewest, or null if there is none to go by.
    @Nullable
    private static Set<Item> fewestNeededItems(Recipe<?> recipe, Predicate<Ingredient> listsAllItems) {
        if (!NEEDS_ITS_INGREDIENTS.contains(recipe.getClass())) {
            return null;
        }
        Set<Item> fewest = null;
        for (Ingredient ingredient : recipe.getIngredients()) {
            // An empty one stands for an empty slot.
            if (ingredient.isEmpty() || !listsAllItems.test(ingredient)) {
                continue;
            }
            Set<Item> items = new HashSet<>();
            for (ItemStack stack : ingredient.getItems()) {
                items.add(stack.getItem());
            }
            if (fewest == null || items.size() < fewest.size()) {
                fewest = items;
            }
        }
        return fewest;
    }

    public Optional<RecipeHolder<?>> first(RecipeInput input, Level level) {
        int found = search(input, position -> matches(position, input, level));
        return found == NONE ? Optional.empty() : Optional.of(this.recipes[found]);
    }

    /** All recipes that match, in a list the caller may change. */
    public List<RecipeHolder<?>> all(RecipeInput input, Level level) {
        List<RecipeHolder<?>> found = new ArrayList<>();
        search(input, position -> {
            if (matches(position, input, level)) {
                found.add(this.recipes[position]);
            }
            return false;
        });
        return found;
    }

    /** As {@link #all}, in the order of {@code RecipeManager.getRecipesFor}. */
    public List<RecipeHolder<?>> allByName(RecipeInput input, Level level) {
        List<RecipeHolder<?>> found = all(input, level);
        found.sort(Comparator.comparing(recipe ->
            recipe.value().getResultItem(level.registryAccess()).getDescriptionId()));
        return found;
    }

    // The type of the recipes is that of the input.
    @SuppressWarnings("unchecked")
    private boolean matches(int position, RecipeInput input, Level level) {
        return ((Recipe<RecipeInput>) this.recipes[position].value()).matches(input, level);
    }

    int filedRecipes() {
        return this.recipes.length - this.alwaysTried.length;
    }

    // Goes through the lists of positions in step, so that none is tried twice or out of order.
    // Returns where it was told to stop, or NONE.
    private int search(RecipeInput input, IntPredicate stopAt) {
        List<int[]> lists = listsFor(input);
        int[] next = new int[lists.size()];
        int position = lowest(lists, next);
        while (position != NONE && !stopAt.test(position)) {
            for (int i = 0; i < next.length; i++) {
                int[] list = lists.get(i);
                if (next[i] < list.length && list[next[i]] == position) {
                    next[i]++;
                }
            }
            position = lowest(lists, next);
        }
        return position;
    }

    private static int lowest(List<int[]> lists, int[] next) {
        int lowest = NONE;
        for (int i = 0; i < next.length; i++) {
            int[] list = lists.get(i);
            if (next[i] < list.length && list[next[i]] < lowest) {
                lowest = list[next[i]];
            }
        }
        return lowest;
    }

    private List<int[]> listsFor(RecipeInput input) {
        List<int[]> lists = new ArrayList<>();
        lists.add(this.alwaysTried);
        Set<Item> seen = new HashSet<>();
        for (int slot = 0; slot < input.size(); slot++) {
            ItemStack stack = input.getItem(slot);
            if (!stack.isEmpty() && seen.add(stack.getItem())) {
                int[] list = this.byItem.get(stack.getItem());
                if (list != null) {
                    lists.add(list);
                }
            }
        }
        return lists;
    }
}
