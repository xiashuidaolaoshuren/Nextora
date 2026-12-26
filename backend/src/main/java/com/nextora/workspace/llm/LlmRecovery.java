package com.nextora.workspace.llm;

import com.nextora.workspace.common.CurrentUser;
import com.nextora.workspace.common.OwnerWorkGate;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Single-process startup recovery. A possibly sent action is never automatically requeued. */
@Component
class LlmRecovery implements SmartInitializingSingleton {
    private final OwnerWorkGate gate;
    private final CurrentUser user;
    private final LlmActionRepository actions;

    LlmRecovery(OwnerWorkGate gate, CurrentUser user, LlmActionRepository actions) {
        this.gate = gate;
        this.user = user;
        this.actions = actions;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (gate.state().purgePending()) return;
        gate.inOwnerTransaction(() -> {
            actions.interruptOpenActions(user.userId(), gate.currentEpoch());
            return null;
        });
    }
}
