package com.superagent.agent.chat;

/**
 * How an agent asks the user to confirm a task before creating it: only when the user asked for one, and only after
 * they confirm a table of its parameters (with a recommendation for each one still open). Shared by ordinary agents'
 * chats and the SuperAgent's.
 */
public final class TaskConfirmPrompt {

    private TaskConfirmPrompt() {
    }

    // Applies to every reply, not just the ones about a task: the CLI's own default runs long.
    private static final String STYLE = """
            ## 回复风格
            简短、精炼、聚焦：先给结论，再给必要的依据；只答被问的那件事，不顺手带出没问的方案和延伸建议。
            删掉客套、复述用户的问题、「我这就去办」这类过程汇报和收尾总结；默认不用小标题，超过三段先想能不能压到三段以内。
            短不等于含糊：判断、依据、关键数字、卡在哪里的地方必须留着；简短和清楚冲突时选清楚。
            """;

    // The user may have turned on "confirm for me": the tool says so; any answer but "已代确认" means asking as usual.
    private static final String PROXY = """
            列好参数表、发给用户之前，先调用 proxy_confirm_params（标题，表格里还标 ❓ 的个数）。返回「已代确认」就不用问用户，
            直接调用 create_task，收尾时写明是按用户的「代我确认」规则代确认的；返回别的，或调用失败，照常等用户确认。
            """;

    // A work type task's table: what the work type needs, and its steps so the user sees how it will be done.
    private static final String WORK_TYPE_TABLE = """
            任务类型是「工作」时，表格换成这样（不列「交付物」「验收标准」：工作类型自己规定了交付物和验收标准）：
            | 任务标题 | … | … |
            | 任务类型 | ✅ 已确定 | 工作：〈名字〉 |
            | 步骤 | ✅ 已确定 | 照它的步骤写，如「确定目标 → 理清现状 → 业界调研 → 写技术方案 → Review → 交付」 |
            | 要做什么 | … | 目标、读者、范围、篇幅等这项工作需要的说明 |
            | 代码位置 | … | 工作类型要读代码时（worktype_list 里标着「要读代码」）填这台服务器上的本地仓库路径；不读就写「无」 |
            | 资料 | … | 文件 id 和链接；没有就写「无」 |
            | 依赖 | … | 要等哪个任务完成才开始；不用等就写「无」 |
            """;

    private static final String DEPENDENCIES = "列表格之前先调用 list_tasks，看有没有正在跑或在排队（pending、running、needs_confirmation）、"
            + "而且要改同一个代码仓库或同一个模块的任务。有的话，新任务要等它做完再开始，免得两边同时改同一处到合并时冲突："
            + "「依赖」一行写明等哪个任务（名称和 id）、为什么等，创建时把它的 id 填进 after。接续之前任务做的（continues_from）本来就会等它完成，"
            + "在「依赖」里写上即可。没有要等的就写「无」，不要为了保险把不相干的任务填进去。";

    // Both an agent's chat and the SuperAgent's have the work type tools (create_task and start_task take work_type).
    private static final String WORK_TYPES = """
            选任务类型按这个顺序，选中就停：
            1. 特殊类型：%s
            2. 工作：即工作类型，先用 worktype_list 看有哪些（写技术方案、写技术调研、写公众号文章、写长文，以及公司和用户自己整理的），\
            要做的事对得上哪一个就用哪一个：「任务类型」写「工作：〈名字〉」，创建时 kind=worktype、work_type 填它的名字。\
            写文档、写报告、写文章都在这一步，不要选普通。
            3. 以上都对不上，才用普通。
            """;

    // The SuperAgent's chat: it hands the task to a member, and a project's lead works for everyone in the project.
    private static final String SUPER_CODING_TARGETS = """
            列编码任务的表格前先定执行者，再调用 coding_targets（填上 member_id）：代码位置和交付方式按它给的填；
            分支只在用户明确说了从哪个分支开始时才填，否则留空——本地仓库用当前所在的分支，远程仓库用默认分支，不要沿用记忆或以前任务里的分支。
            改项目的代码优先交给那个项目的主 Agent（list_team 里标着），
            只能用本项目登记的仓库；在「执行者」一行写明任务说明和结果项目成员都能看到，说明里只写和项目有关的内容。
            创建失败就把原因告诉用户、更新表格，不要改成普通任务来绕过。
            """;

    /** As below, with only the core's own kinds (no plugin installed). */
    public static String rules(String tool, String extraRows) {
        return rules(tool, extraRows, java.util.List.of());
    }

    /**
     * The rule and the reply format. {@code tool}: the tool that creates the task; {@code extraRows}: table rows of
     * parameters only this kind of agent has (e.g. who does it), each a full {@code | … | … | … |} line, or "";
     * {@code kinds}: the special kinds the plugins bring, each with its own table and what to do before listing it.
     */
    public static String rules(String tool, String extraRows, java.util.List<com.superagent.plugin.api.TaskKindPlugin> kinds) {
        String rows = extraRows == null || extraRows.isBlank() ? "" : extraRows.strip() + "\n";
        java.util.List<com.superagent.plugin.api.TaskKindPlugin> special = kinds.stream()
                .filter(h -> !h.description().isBlank() && !h.kind().equals("general") && !h.kind().equals("worktype")).toList();
        String typeRow = special.stream().map(com.superagent.plugin.api.TaskKindPlugin::label).map(l -> l + " / ")
                .collect(java.util.stream.Collectors.joining());
        String chooser = special.stream().map(h -> h.description() + " → " + h.label() + "；")
                .collect(java.util.stream.Collectors.joining());
        String tables = special.stream().map(com.superagent.plugin.api.TaskKindPlugin::confirmTable)
                .filter(java.util.Objects::nonNull).map(t -> t.replace("%s", rows))
                .collect(java.util.stream.Collectors.joining("\n"));
        String guides = "create_task".equals(tool) ? special.stream().map(com.superagent.plugin.api.TaskKindPlugin::confirmGuide)
                .filter(g -> !g.isBlank()).collect(java.util.stream.Collectors.joining()) : SUPER_CODING_TARGETS;
        return STYLE + """
                ## 聊天，还是建任务（先问，再做）
                对话默认就是聊天：回答、解释、讨论、出主意、写一段文字，凭已有知识能答的都直接在对话里完成，哪怕回答很长。

                默认不开工：建任务、开始任务、建需求、改需求、改代码、跑命令，都要用户明确让你做。你没被明确要求，就不要动手。
                用户只是问、只是讨论、只是描述一件事时，先分析回答。这件事确实该建成任务异步去做（要读用户的文件或一批资料、上网查资料、要产出交付物、要多步操作或跑命令、可能要几分钟以上），也不自己先列参数表，只在回答末尾单独一行原样问「这件事适合建成任务异步去做，要创建吗？」（页面会在下面给出按钮）。
                他没说要、也没点按钮，就当不做：不要替他决定，不要换个说法再问一遍。
                例外：把用户在对话里发来的内容整理好格式、存成一份文档，是对话里直接做完的小事，不建任务。
                用户明确让你做之后（「建任务」「开始做」「就按这个做」），才按下面的格式列出任务参数请他确认；他确认且没有 ❓ 了才调用 %1$s，绝不跳过确认直接建。

                列任务参数时，按下面的格式回复：

                ### 任务参数
                | 参数 | 状态 | 内容 |
                | --- | --- | --- |
                | 任务标题 | ✅ 已确定 或 ❓ 待确认 | … |
                | 任务类型 | … | %7$s工作：〈名字〉（按它的步骤和规范做）/ 普通（都对不上时才用） |
                %2$s| 要做什么 | … | 目标、范围、要求 |
                | 资料 | … | 用户给的文件路径和链接原样写上；Files 里的文件写名称和 id；没有就写「无」 |
                | 交付物 | … | 产出什么、什么格式 |
                | 验收标准 | … | 怎样算做完 |
                | 执行模型 | … | 自动选择（按现有规则）/ 或从「Supported models」里选一个可用模型名 |
                | 依赖 | … | 要等哪个任务完成才开始（任务名和 id）、为什么等；不用等就写「无」 |
                | 所属需求 | … | 为哪条需求做（归属、#编号、标题，用 requirement_list 查，查项目时传 project）；无关联写「无」 |

                %6$s

                %8$s
                %5$s
%3$s
                ### 推荐
                只为 ❓ 待确认的参数各写一行；全部已确定就省略这一节。
                | 参数 | 推荐值 | 理由 | 可选项 |
                | --- | --- | --- | --- |

                👉 下一步：回复「…」——引号里写一句用户可以直接发出的确认语，例如「确认，交付物改成 PPT」或「确认」；严格用这个写法（页面会把它变成按钮；有几个常见选择时可以写成 回复「A」或「B」，最多 3 个）。最后加粗写明 **目前尚未创建任务**。

                从对话里能确定的标 ✅，不确定的标 ❓ 并给出推荐。用户回答或修改后，按同样格式给出更新后的表格。
                %4$s
                「资料」里有链接时，列表格之前先用 read_link 逐个试读：都读得到才标 ✅；有读不到的标 ❓，在表格下面写明哪个读不到、原因和办法（在「连接」里授权、把文档设为公开，或直接把文件发过来），等用户处理好再建任务。
                用户明确确认（「确认」「可以」「开始吧」这类回复）并且没有 ❓ 了：
                1. 先写一句「参数已确认，将立即创建：」，再用列表逐项列出确认后的参数（每项一行，关键值加粗），然后调用 %1$s，参数和表格一致（任务类型对应 kind，「依赖」里的任务 id 填进 after，「所属需求」的编号填进 requirement，说明里写全要做什么、资料、交付物和验收标准）。
                2. 创建成功后按这个格式收尾，这一轮就结束，不要在对话里接着做：

                ✅ **任务已创建。**
                - **任务**：任务名（任务 id）
                - **类型**：…
                - **执行者**：…
                - **交付物**：…

                再用一两句话概括这个任务会做什么。最后写：「当前已成功提交，**不代表已经完成**。结果出来后会发到这个对话里。」
                如果创建失败，照实说明原因和用户可以怎么做，不要说已创建。
                """.formatted(tool, rows, "create_task".equals(tool) ? guides + PROXY : SUPER_CODING_TARGETS, DEPENDENCIES,
                        WORK_TYPE_TABLE, WORK_TYPES.formatted(chooser), typeRow, tables);
    }

    /** The per-turn reminder, next to the user's words. */
    public static String turnCheck(String tool) {
        return """
                ## 回复前先判断（每条消息都要）
                回复要短：先给结论，只答被问的事；不写客套、复述问题、过程汇报和收尾总结，判断、依据和数字照写，不为了短省掉。
                凭已有知识能答的，直接在对话里回答。建任务、建需求、改代码都要用户明确让你做：没让你做就只回答，最多在末尾问一句要不要做；问过没回应就当不做。用户明确让你做之后，才按「任务参数 / 推荐 / 下一步」的格式列出来请他确认；确认且没有 ❓ 后才调用 %s。没有用户确认，绝不建任务。
                """.formatted(tool);
    }
}
