import csv
import tempfile
import unittest
from pathlib import Path

from tools.prepare_aeconvs_arabic import build_conversations


def row(conv_id, role, text):
    return {"conv_id": str(conv_id), "role": role, "conv_txt": text}


class AEConvsPreparationTests(unittest.TestCase):
    def test_human_dialogue_is_converted_to_alternating_chat_roles(self):
        rows = [
            row(1, "متحدث", "أشعر بالقلق قبل الامتحان ولا أعرف كيف أستعد."),
            row(1, "مستمع", "أفهم شعورك، ما رأيك أن نقسم المراجعة إلى خطوات صغيرة؟"),
            row(1, "متحدث", "هذه فكرة جيدة، سأبدأ بالمادة الأصعب أولا."),
            row(1, "مستمع", "بالتوفيق، وخذ فترات راحة قصيرة بين كل خطوة وأخرى."),
            row(2, "speaker", "أحتاج إلى تنظيم وقتي في العمل والدراسة."),
            row(2, "listener", "جرب وضع جدول واقعي وتحديد الأولويات كل صباح."),
            row(2, "speaker", "سأجرب ذلك هذا الأسبوع وأتابع النتائج."),
            row(2, "listener", "ابدأ بخطوات بسيطة وعدل الجدول حسب ما يناسبك."),
        ]
        conversations, stats = build_conversations(rows)
        self.assertEqual(2, stats["selected_conversations"])
        self.assertEqual(8, stats["selected_messages"])
        self.assertEqual("user", conversations[0]["messages"][0]["role"])
        self.assertEqual("assistant", conversations[0]["messages"][1]["role"])

    def test_rejects_pii_short_non_arabic_and_unbalanced_conversations(self):
        rows = [
            row(1, "متحدث", "لدي عنوان بريدي user@example.com وأحتاج إلى مساعدة."),
            row(1, "مستمع", "يمكنني مساعدتك في فهم هذه المشكلة خطوة بخطوة."),
            row(1, "متحدث", "سأشارك بريدي مرة أخرى user@example.com."),
            row(1, "مستمع", "لا تشارك بياناتك الشخصية في مكان عام."),
            row(2, "speaker", "I need help planning my day and my studies."),
            row(2, "listener", "Try making a simple schedule and review it each evening."),
            row(2, "speaker", "I can do that and see how it works this week."),
            row(2, "listener", "Start small and make changes if the plan feels too difficult."),
            row(3, "متحدث", "مرحبا"),
            row(3, "مستمع", "أهلا بك في أي وقت."),
            row(3, "متحدث", "كيف يمكنني ترتيب يومي بشكل أفضل؟"),
            row(3, "مستمع", "اكتب مهامك ثم رتبها حسب الأولوية."),
            row(4, "متحدث", "أحتاج إلى نصيحة في التعامل مع ضغط الدراسة."),
            row(4, "متحدث", "حاول تقسيم العمل إلى مهام صغيرة."),
            row(4, "متحدث", "خذ وقتا للراحة ولا تحمل نفسك أكثر مما تستطيع."),
            row(4, "مستمع", "سأحاول تطبيق هذه النصائح."),
        ]
        conversations, stats = build_conversations(rows)
        # Conv 1 rejected for email/PII, conv 2 for non-Arabic, conv 3 for too-short turn,
        # conv 4 for non-alternating roles.
        self.assertEqual([], conversations)
        self.assertEqual(3, stats["rejected_conversations"])  # the PII-only tree is dropped before grouping
        self.assertGreaterEqual(stats["rejected_rows"], 4)

    def test_csv_file_is_read_with_role_and_conversation_columns(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "aeconvs.csv"
            rows = [
                row(77, "speaker", "أشعر بالإحباط لأنني لم أنجز أهدافي هذا الأسبوع."),
                row(77, "listener", "من الطبيعي أن يحدث ذلك، ما الشيء الصغير الذي يمكنك البدء به غدا؟"),
                row(77, "speaker", "سأبدأ بترتيب مكتبي وإنجاز مهمة واحدة قبل الظهر."),
                row(77, "listener", "هذا هدف واضح ومناسب، أتمنى لك يوما موفقا."),
            ]
            with path.open("w", newline="", encoding="utf-8") as file:
                writer = csv.DictWriter(file, fieldnames=["conv_id", "role", "conv_txt"])
                writer.writeheader()
                writer.writerows(rows)
            with path.open("r", newline="", encoding="utf-8") as file:
                read = list(csv.DictReader(file))
            conversations, stats = build_conversations(read)
            self.assertEqual(1, stats["selected_conversations"])
            self.assertEqual(4, len(conversations[0]["messages"]))


if __name__ == "__main__":
    unittest.main()
