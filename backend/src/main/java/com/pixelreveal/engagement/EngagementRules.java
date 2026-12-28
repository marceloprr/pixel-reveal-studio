package com.pixelreveal.engagement;

import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.project.model.ProjectModels.Audience;
import com.pixelreveal.project.model.ProjectModels.Project;
import org.springframework.stereotype.Service;

@Service
public class EngagementRules {
    private final LocalizationService localization;

    public EngagementRules(LocalizationService localization) {
        this.localization = localization;
    }

    public String resolveEngagementMessage(Project project, String language) {
        if (project.engagement == null || !project.engagement.enabled) {
            return null;
        }
        if (project.localized != null && project.localized.get(language) != null
                && project.localized.get(language).engagementMessage != null
                && !project.localized.get(language).engagementMessage.isBlank()) {
            String custom = project.localized.get(language).engagementMessage;
            if (project.audience == Audience.MADE_FOR_KIDS && isCommentPrompt(custom)) {
                return localization.msg(language, "engage.kids.positive");
            }
            return custom;
        }
        if (project.engagement.subscribeAnimation) {
            return localization.msg(language, "engage.subscribeCta");
        }
        if (project.audience == Audience.MADE_FOR_KIDS) {
            return localization.msg(language, "engage.kids.positive");
        }
        if (project.engagement.commentPrompt) {
            return localization.msg(language, "engage.likeIfRight");
        }
        return localization.msg(language, "engage.didYou");
    }

    public boolean allowsCommentPrompt(Audience audience) {
        return audience != Audience.MADE_FOR_KIDS;
    }

    private boolean isCommentPrompt(String text) {
        String lower = text.toLowerCase();
        return lower.contains("comment") || lower.contains("coment");
    }
}
