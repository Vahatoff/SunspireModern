package ru.navihacker.sunspire.compat;

import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.ModeledEntity;
import com.ticxo.modelengine.api.nms.entity.HitboxEntity;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

/**
 * Resolves ModelEngine R4 hitboxes, relays, and active models back to their underlying Bukkit LivingEntity
 * so Sunspire shells and ramming damage ModelEngine bosses/vehicles reliably.
 */
public final class ModelEngineBridge {

    public LivingEntity resolveLivingEntity(Entity entity) {
        if (entity == null) return null;
        if (entity instanceof LivingEntity living) {
            return living;
        }
        try {
            var tracker = ModelEngineAPI.getInteractionTracker();
            if (tracker != null) {
                HitboxEntity hb = tracker.getHitbox(entity.getUniqueId());
                if (hb != null && hb.getBone() != null && hb.getBone().getActiveModel() != null) {
                    ModeledEntity me = hb.getBone().getActiveModel().getModeledEntity();
                    if (me != null && me.getBase() != null && me.getBase().getOriginal() instanceof LivingEntity living) {
                        return living;
                    }
                }
                ActiveModel relayModel = tracker.getModelRelay(entity.getEntityId());
                if (relayModel != null && relayModel.getModeledEntity() != null && relayModel.getModeledEntity().getBase() != null) {
                    if (relayModel.getModeledEntity().getBase().getOriginal() instanceof LivingEntity living) {
                        return living;
                    }
                }
                Integer baseId = tracker.getEntityRelay(entity.getEntityId());
                if (baseId != null) {
                    ModeledEntity me = ModelEngineAPI.getModeledEntity(baseId);
                    if (me != null && me.getBase() != null && me.getBase().getOriginal() instanceof LivingEntity living) {
                        return living;
                    }
                }
            }
            ModeledEntity direct = ModelEngineAPI.getModeledEntity(entity);
            if (direct != null && direct.getBase() != null && direct.getBase().getOriginal() instanceof LivingEntity living) {
                return living;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public boolean isModelEngineHitbox(Entity entity) {
        if (entity == null) return false;
        try {
            var tracker = ModelEngineAPI.getInteractionTracker();
            if (tracker == null) return false;
            return tracker.getHitbox(entity.getUniqueId()) != null
                    || tracker.getModelRelay(entity.getEntityId()) != null
                    || tracker.getEntityRelay(entity.getEntityId()) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
