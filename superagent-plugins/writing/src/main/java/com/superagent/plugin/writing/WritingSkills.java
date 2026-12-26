package com.superagent.plugin.writing;

import com.superagent.plugin.api.BuiltInSkills;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The writing plugin's built-ins: four work types (technical design, technical research, a WeChat article, a long
 * piece; their text in resources/worktypes).
 */
@Component
public class WritingSkills implements BuiltInSkills {

    static final String WORK_TYPES = "工作类型";

    @Override
    public List<SkillSeed> skills() {
        List<SkillSeed> out = new java.util.ArrayList<>();
        out.add(workType("写技术方案", "写一份技术方案：确定目标 → 理清现状 → 业界调研 → 写技术方案 → Review → 交付。适合要给团队评审、据此开工的设计文档。",
                "tech-design"));
        out.add(workType("写技术调研", "做一次技术调研：确定问题 → 摸清情况 → 对比候选方案 → 写调研报告 → Review → 交付。适合选型、可行性分析。",
                "tech-research"));
        out.add(workType("写公众号文章", "写一篇公众号文章：确定读者和要点 → 收集资料 → 列提纲 → 写文章 → Review → 交付。", "wechat-article"));
        out.add(workType("写长文", "写一篇长文（报告、讲义、说明文）：确定目标 → 收集资料 → 列提纲 → 写正文 → Review → 交付。没有更合适的写作类工作类型时用它。",
                "long-form"));
        return out;
    }

    private SkillSeed workType(String name, String description, String file) {
        return new SkillSeed(name, description, WORK_TYPES, text("/worktypes/" + file + ".md"), List.of());
    }
}
