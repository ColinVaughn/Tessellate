package org.texboobcat.tessellate.gametest;

import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

// With FastSuite installed, these cover its recipe manager too.
public final class RecipeGameTestCases {

    public static final String BATCH = "recipes";

    private static final int THREADS = 4;
    private static final int ROUNDS = 5000;
    private static final int TASKS = 4;

    private RecipeGameTestCases() {
    }

    public static void aNewShapelessRecipeMatchesOnEveryThread(GameTestHelper helper) {
        ItemStack[] wools = helper.getLevel().registryAccess().registryOrThrow(Registries.ITEM)
            .stream()
            .filter(item -> item.toString().endsWith("_wool")).map(ItemStack::new)
            .toArray(ItemStack[]::new);
        List<ShapelessRecipe> recipes = IntStream.range(0, ROUNDS).mapToObj(i -> new ShapelessRecipe("",
            CraftingBookCategory.MISC, new ItemStack(Items.BEDROCK), NonNullList.of(Ingredient.EMPTY,
                Ingredient.of(wools), Ingredient.of(Items.STICK)))).toList();
        AtomicInteger[] arrived = Collections.nCopies(ROUNDS, 0).stream().map(AtomicInteger::new)
            .toArray(AtomicInteger[]::new);
        AtomicInteger missed = new AtomicInteger();
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        Runnable matchAll = () -> {
            for (int round = 0; round < ROUNDS; round++) {
                CraftingInput input = CraftingInput.of(2, 1,
                    List.of(wools[wools.length - 1].copy(), new ItemStack(Items.STICK)));
                awaitOthers(arrived[round]);
                if (!matches(recipes.get(round), input, helper.getLevel(), failures)) {
                    missed.incrementAndGet();
                }
            }
        };
        List<Thread> threads = IntStream.range(0, THREADS)
            .mapToObj(i -> new Thread(matchAll, "recipe-test-" + i)).toList();
        threads.forEach(Thread::start);
        threads.forEach(RecipeGameTestCases::join);
        helper.assertTrue(missed.get() == 0 && failures.isEmpty(),
            missed + " matches missed, " + failures.size() + " of them with an exception: "
                + failures.stream().findFirst().orElse(null));
        helper.succeed();
    }

    private static void awaitOthers(AtomicInteger arrived) {
        arrived.incrementAndGet();
        while (arrived.get() < THREADS) {
            Thread.onSpinWait();
        }
    }

    private static boolean matches(ShapelessRecipe recipe, CraftingInput input, ServerLevel level,
                                   List<Throwable> failures) {
        try {
            return recipe.matches(input, level);
        } catch (RuntimeException e) {
            failures.add(e);
            return false;
        }
    }

    private static void join(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted waiting for " + thread.getName(), e);
        }
    }

    public static void regionThreadsFindTheRecipesTheMainThreadFinds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        RecipeManager recipes = level.getRecipeManager();
        List<CraftingInput> grids = grids(recipes);
        List<SingleRecipeInput> blocks = recipes.getAllRecipesFor(RecipeType.STONECUTTING).stream()
            .map(recipe -> recipe.value().getIngredients().getFirst().getItems())
            .filter(items -> items.length > 0).map(items -> new SingleRecipeInput(items[0])).toList();
        helper.assertTrue(grids.size() > 500 && blocks.size() > 100,
            "only " + grids.size() + " grids and " + blocks.size() + " blocks to look up");

        List<Object> expected = lookUp(level, grids, blocks);
        List<List<Object>> found = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger onWorkers = new AtomicInteger();
        RegionWorkers.runAllAndWait(Collections.nCopies(TASKS, () -> {
            if (RegionWorkers.isWorkerThread()) {
                onWorkers.incrementAndGet();
            }
            found.add(lookUp(level, grids, blocks));
        }));
        helper.assertTrue(onWorkers.get() == TASKS, "not on region threads");
        for (List<Object> results : found) {
            for (int i = 0; i < expected.size(); i++) {
                helper.assertTrue(expected.get(i).equals(results.get(i)),
                    "found " + results.get(i) + " instead of " + expected.get(i));
            }
        }
        helper.succeed();
    }

    private static List<Object> lookUp(ServerLevel level, List<CraftingInput> grids,
                                       List<SingleRecipeInput> blocks) {
        RecipeManager recipes = level.getRecipeManager();
        List<Object> found = new ArrayList<>();
        for (CraftingInput shared : grids) {
            // Matching changes the input for a moment, so threads cannot share one.
            CraftingInput grid = CraftingInput.of(shared.width(), shared.height(), shared.items());
            Optional<RecipeHolder<CraftingRecipe>> first =
                recipes.getRecipeFor(RecipeType.CRAFTING, grid, level);
            found.add(first);
            found.add(recipes.getRecipesFor(RecipeType.CRAFTING, grid, level));
        }
        for (SingleRecipeInput block : blocks) {
            Optional<RecipeHolder<StonecutterRecipe>> first =
                recipes.getRecipeFor(RecipeType.STONECUTTING, block, level);
            found.add(first);
            found.add(recipes.getRecipesFor(RecipeType.STONECUTTING, block, level));
        }
        return found;
    }

    // What each recipe asks for, and the same with one item too many, which few recipes take.
    private static List<CraftingInput> grids(RecipeManager recipes) {
        List<CraftingInput> grids = new ArrayList<>();
        for (RecipeHolder<CraftingRecipe> holder : recipes.getAllRecipesFor(RecipeType.CRAFTING)) {
            List<ItemStack> stacks = new ArrayList<>(holder.value().getIngredients().stream()
                .map(ingredient -> ingredient.getItems().length == 0 ? ItemStack.EMPTY
                    : ingredient.getItems()[0].copy()).toList());
            if (stacks.isEmpty()) {
                continue;
            }
            int width = holder.value() instanceof ShapedRecipe shaped ? shaped.getWidth() : stacks.size();
            grids.add(CraftingInput.of(width, stacks.size() / width, stacks));
            stacks.add(new ItemStack(Items.BEDROCK));
            grids.add(CraftingInput.of(stacks.size(), 1, stacks));
        }
        return grids;
    }
}
