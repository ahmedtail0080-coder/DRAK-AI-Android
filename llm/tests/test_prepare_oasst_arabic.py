import unittest

from tools.prepare_oasst_arabic import build_conversations, is_eligible


def message(message_id, parent_id, role, text, *, tree="t1", rank=None, **overrides):
    row = {
        "message_id": message_id,
        "parent_id": parent_id,
        "message_tree_id": tree,
        "role": role,
        "text": text,
        "lang": "ar",
        "review_result": True,
        "deleted": False,
        "synthetic": False,
        "tree_state": "ready_for_export",
        "rank": rank,
        "review_count": 2,
        "labels": {"name": [], "value": []},
    }
    row.update(overrides)
    return row


class OASSTArabicPreparationTests(unittest.TestCase):
    def test_keeps_only_clean_arabic_and_selects_best_ranked_response_path(self):
        rows = [
            message("u1", None, "prompter", "سؤال عربي"),
            message("a-bad", "u1", "assistant", "رد أقل جودة", rank=1.0),
            message("a1", "u1", "assistant", "رد عربي جيد", rank=0.0),
            message("u2", "a1", "prompter", "سؤال متابعة"),
            message("a2", "u2", "assistant", "إجابة المتابعة", rank=0),
            message("en1", None, "prompter", "english", tree="t2", lang="en"),
            message("private1", None, "prompter", "نص فيه بيانات شخصية", tree="t3",
                    labels={"name": ["pii"], "value": [1]}),
            message("synthetic1", None, "prompter", "نص مولد", tree="t4", synthetic=True),
            message("deleted1", None, "prompter", "نص محذوف", tree="t5", deleted=True),
        ]
        selected, stats = build_conversations(rows)
        self.assertEqual(1, len(selected))
        self.assertEqual(
            [
                {"role": "user", "content": "سؤال عربي"},
                {"role": "assistant", "content": "رد عربي جيد"},
                {"role": "user", "content": "سؤال متابعة"},
                {"role": "assistant", "content": "إجابة المتابعة"},
            ],
            selected[0]["messages"],
        )
        self.assertEqual(1, stats["selected_conversations"])
        self.assertEqual(4, stats["messages_in_selected_paths"])

    def test_rejects_wrong_roles_and_unreviewed_messages(self):
        row = message("x", None, "tool", "غير مقبول")
        self.assertFalse(is_eligible(row))
        row = message("y", None, "prompter", "غير مقبول", review_result=False)
        self.assertFalse(is_eligible(row))


if __name__ == "__main__":
    unittest.main()
