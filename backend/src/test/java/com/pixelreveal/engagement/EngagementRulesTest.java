package com.pixelreveal.engagement;

import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.project.model.ProjectModels.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EngagementRulesTest {
    @Test
    void madeForKidsAvoidsCommentPrompt() {
        EngagementRules rules = new EngagementRules(new LocalizationService());
        Project p = new Project();
        p.audience = Audience.MADE_FOR_KIDS;
        p.engagement.enabled = true;
        LocalizedContent lc = new LocalizedContent();
        lc.engagementMessage = "Tell us your guess in the comments!";
        p.localized.put("en-US", lc);
        String msg = rules.resolveEngagementMessage(p, "en-US");
        assertNotNull(msg);
        assertFalse(msg.toLowerCase().contains("comment"));
        assertFalse(rules.allowsCommentPrompt(Audience.MADE_FOR_KIDS));
    }
}
