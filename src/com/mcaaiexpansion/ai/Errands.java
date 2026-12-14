package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

/**
 * Whether a villager may go on one of its own small errands (resting in the infirmary, treating someone, putting
 * leftover blocks away). Never in a fight, while called out to defend the village, asleep, riding, up a scaffold,
 * talking, following or told to stay, or while doing something a player gave it.
 */
final class Errands {
    static boolean free(VillagerEntityMCA v) {
        if (!v.isAlive() || v.isSleeping() || v.isPassenger() || Meals.eating(v) || Ages.babbles(v)) {
            return false;
        }
        var brain = v.getVillagerBrain();
        if (brain.getMoveState() != MoveState.MOVE || brain.isPanicking()) {
            return false;
        }
        Chore job = brain.getCurrentJob();
        if (job != null && job != Chore.NONE) {
            return false;
        }
        return !(Defence.called(v) || Combat.fighting(v) || Combat.fleeing(v) || v.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)
                || Attention.get(v.getUUID()) != null || Lead.active(v) || Dates.active(v) || Plans.active(v) || Promises.walking(v)
                || Contracts.working(v) != null || Duties.post(v) != null || Duties.fetching(v) || March.active(v) || CraftJobs.busy(v)
                || com.mcaaiexpansion.build.Builds.onScaffold(v));
    }

    private Errands() {
    }
}
