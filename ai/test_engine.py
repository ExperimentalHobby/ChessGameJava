"""engine.py の評価関数と minimax + alpha-beta 探索を検証する。

実行: py -m unittest discover -s ai -p "test_*.py"
"""
import re
import time
import unittest
from unittest import mock

import engine


def full_negamax(state, depth, ply):
    """枝刈りなしの参照 negamax。alpha-beta の結果照合に使う。

    depth 0 では engine.negamax と同じく quiescence を呼ぶ（静止探索自体は
    alpha-beta 込みのため、ここで evaluate に戻すと比較対象が食い違う）。
    """
    moves = engine.legal_moves(state)
    if not moves:
        if engine.in_check(state):
            return -engine.MATE + ply
        return 0
    if depth == 0:
        return engine.quiescence(state, -engine.INF, engine.INF)
    best = -engine.INF
    for mv in moves:
        score = -full_negamax(engine.make_move(state, mv), depth - 1, ply + 1)
        best = max(best, score)
    return best


class EvaluateTest(unittest.TestCase):
    def test_startpos_is_balanced(self):
        # 初期局面は左右・上下対称なので評価は 0
        self.assertEqual(engine.evaluate(engine.parse_fen(engine.STARTPOS)), 0)

    def test_extra_material_favors_side(self):
        # 黒のクイーンが無い局面。他の駒は全て開始位置のまま(PSTは白黒対称に相殺)なので、
        # 差分は白クイーンの材料価値(900)+その開始マスd1のPST補正(-5)=895に一致するはず
        fen = "rnb1kbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        self.assertEqual(engine.evaluate(engine.parse_fen(fen)), 895)


class ZobristHashTest(unittest.TestCase):
    def test_hash_is_deterministic(self):
        # 同じFENから2回計算しても同じハッシュになる
        state_a = engine.parse_fen(engine.STARTPOS)
        state_b = engine.parse_fen(engine.STARTPOS)

        self.assertEqual(engine.zobrist_hash(state_a), engine.zobrist_hash(state_b))

    def test_hash_differs_by_side_to_move(self):
        # 盤面・キャスリング権・アンパッサンが同一でも手番が違えば異なるハッシュになる
        white_to_move = engine.parse_fen(
            "4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        black_to_move = engine.parse_fen(
            "4k3/8/8/8/8/8/8/4K3 b - - 0 1")

        self.assertNotEqual(engine.zobrist_hash(white_to_move), engine.zobrist_hash(black_to_move))

    def test_hash_differs_for_different_positions(self):
        # 明らかに異なる局面同士は異なるハッシュになる
        startpos = engine.parse_fen(engine.STARTPOS)
        after_e4 = engine.parse_fen(
            "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1")

        self.assertNotEqual(engine.zobrist_hash(startpos), engine.zobrist_hash(after_e4))


class TranspositionTableTest(unittest.TestCase):
    def test_negamax_populates_transposition_table(self):
        state = engine.parse_fen(engine.STARTPOS)
        tt = {}

        engine.negamax(state, 2, -engine.INF, engine.INF, 0, engine.SearchContext(tt, None))

        self.assertGreater(len(tt), 0)
        self.assertIn(engine.tt_key(state), tt)

    def test_negamax_returns_cached_value_from_transposition_table(self):
        # ルート局面のエントリに本来の探索結果とは異なる番兵値を仕込み、
        # negamaxがそれをそのまま返す（＝実際にTTを参照している）ことを確認する
        state = engine.parse_fen(engine.STARTPOS)
        sentinel_score = 123456
        key = engine.tt_key(state)
        tt = {key: (100, sentinel_score, engine.TT_EXACT, None)}

        result = engine.negamax(state, 2, -engine.INF, engine.INF, 0, engine.SearchContext(tt, None))

        self.assertEqual(result, sentinel_score)


class TranspositionTableMateScoreTest(unittest.TestCase):
    """置換表に入る詰みスコアは、格納時の ply ではなく読み出し時の ply 基準に補正される（Issue #272）。"""

    # 白番。Ra1-a8# で1手詰み（バックランクメイト）
    MATE_IN_1_FEN = "6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1"
    # 白番。Ra2-a7（またはRb1-b7）の後 Rb8#（Ra8#）で2手詰み
    MATE_IN_2_FEN = "7k/8/8/8/8/8/R7/1R4K1 w - - 0 1"

    def test_mate_score_read_from_tt_at_different_ply_is_adjusted(self):
        state = engine.parse_fen(self.MATE_IN_1_FEN)
        ctx = engine.SearchContext({}, None)

        # ply=2 で探索すると、詰ませる手は ply=3 で成立するため MATE-3 になる
        at_ply_2 = engine.negamax(state, 2, -engine.INF, engine.INF, 2, ctx)
        self.assertEqual(at_ply_2, engine.MATE - 3)

        # 同じ局面を ply=0 から引くと、置換表の値は ply=0 基準（MATE-1）に直されるべき。
        # 補正がないと格納時の MATE-3 がそのまま返り、実際より詰みが遠く見える
        at_ply_0 = engine.negamax(state, 2, -engine.INF, engine.INF, 0, ctx)
        self.assertEqual(at_ply_0, engine.MATE - 1)

    def test_mate_score_helpers_roundtrip_and_leave_normal_scores_untouched(self):
        for ply in (0, 1, 7):
            for score in (engine.MATE - 3, -engine.MATE + 4):
                stored = engine.score_to_tt(score, ply)
                self.assertEqual(engine.score_from_tt(stored, ply), score)
        # 通常の評価値（詰みでない）は補正しない
        self.assertEqual(engine.score_to_tt(150, 5), 150)
        self.assertEqual(engine.score_from_tt(-320, 5), -320)

    def test_mate_in_2_is_reported_consistently_across_depths_with_tt(self):
        # 2手詰みは ply=3 で成立するため、探索深さ3以上では常に MATE-3 を報告するはず
        for depth in (3, 4, 5):
            with self.subTest(depth=depth):
                self.assertEqual(engine.search_value(self.MATE_IN_2_FEN, depth), engine.MATE - 3)

    def test_best_move_finds_a_move_that_mates_in_two_at_every_depth(self):
        for depth in (3, 4, 5):
            with self.subTest(depth=depth):
                self.assertIn(engine.best_move(self.MATE_IN_2_FEN, depth), ("a2a7", "b1b7"))


class SearchContextTest(unittest.TestCase):
    def test_raises_after_node_threshold_when_deadline_passed(self):
        # 期限切れのdeadlineでも、間引き（1024ノードごと）のため即座には送出されない
        ctx = engine.SearchContext({}, deadline=time.monotonic() - 1)
        for _ in range(1023):
            ctx.check_time()
        with self.assertRaises(engine._SearchTimeout):
            ctx.check_time()

    def test_never_raises_without_deadline(self):
        # deadline=Noneは無制限探索を意味するため、何回呼んでも例外は起きない
        ctx = engine.SearchContext({}, deadline=None)
        for _ in range(5000):
            ctx.check_time()


class QuiescenceTest(unittest.TestCase):
    # 検証局面: 白Q e4、白K e1、黒R e8、黒K f8、黒P e6。
    # 唯一の駒取り Qxe6 は Rxe6 で回収される悪手（水平線効果の典型例）。
    HORIZON_FEN = "4rk2/8/4p3/8/4Q3/8/8/4K3 w - - 0 1"

    def test_quiescence_matches_static_eval_when_quiet(self):
        # 駒の取り合いが無い局面では stand pat のまま static eval と一致する
        fen = "4k3/8/8/8/8/8/8/4K2R w K - 0 1"
        state = engine.parse_fen(fen)
        self.assertEqual(
            engine.quiescence(state, -engine.INF, engine.INF),
            engine.evaluate(state))

    def test_quiescence_stands_pat_on_bad_capture(self):
        # ルート局面（白番）: 唯一の駒取り Qxe6 は回収されて大損なので取らない
        state = engine.parse_fen(self.HORIZON_FEN)
        self.assertEqual(
            engine.quiescence(state, -engine.INF, engine.INF),
            engine.evaluate(state))
        self.assertEqual(engine.evaluate(state), 297)

    def test_quiescence_finds_good_recapture(self):
        # Qxe6 適用後（黒番）: static eval は -397 で悪そうに見えるが、
        # 静止探索は Rxe6 の回収を発見し大幅に良い値を返す
        state = engine.parse_fen(self.HORIZON_FEN)
        after_qxe6 = engine.make_move(
            state, (engine.uci_to_idx("e4"), engine.uci_to_idx("e6"), None))
        self.assertEqual(engine.evaluate(after_qxe6), -397)
        self.assertGreater(
            engine.quiescence(after_qxe6, -engine.INF, engine.INF), 0)

    def test_best_move_avoids_horizon_effect_blunder(self):
        # 静止探索導入前は depth=1 で Qxe6（e4e6）を最善手と誤判定してしまう
        self.assertNotEqual(engine.best_move(self.HORIZON_FEN, 1), "e4e6")


class QuiescenceTimeoutTest(unittest.TestCase):
    """静止探索も反復深化の時間予算を尊重する（Issue #273）。タイミングに依存せず決定的に検証する。"""

    # 取り合いが連鎖する局面（Rxe5 などの駒取りが続く）
    CAPTURE_FEN = "4r1k1/4q3/4p3/8/4P3/4Q3/4R3/4K3 w - - 0 1"

    def test_quiescence_checks_time_through_context(self):
        ctx = mock.Mock()
        state = engine.parse_fen(self.CAPTURE_FEN)

        engine.quiescence(state, -engine.INF, engine.INF, ctx)

        self.assertGreater(ctx.check_time.call_count, 0)

    def test_quiescence_raises_timeout_when_deadline_passed(self):
        # 期限切れでも check_time は1024ノードごとにしか確認しないため、ノード数を閾値直前に
        # 設定しておき、静止探索の最初のノードで確認が走る状況にする
        ctx = engine.SearchContext({}, deadline=time.monotonic() - 1)
        ctx.nodes = 1023
        state = engine.parse_fen(self.CAPTURE_FEN)

        with self.assertRaises(engine._SearchTimeout):
            engine.quiescence(state, -engine.INF, engine.INF, ctx)

    def test_quiescence_without_context_has_no_time_limit(self):
        state = engine.parse_fen(self.CAPTURE_FEN)

        score = engine.quiescence(state, -engine.INF, engine.INF)

        self.assertIsInstance(score, int)

    def test_negamax_leaf_quiescence_is_bounded_by_deadline(self):
        # depth=0 で静止探索に入る経路でも、期限切れなら _SearchTimeout が伝播する
        ctx = engine.SearchContext({}, deadline=time.monotonic() - 1)
        ctx.nodes = 1022  # negamax 自身の check_time で1023、静止探索の check_time で1024に達する
        state = engine.parse_fen(self.CAPTURE_FEN)

        with self.assertRaises(engine._SearchTimeout):
            engine.negamax(state, 0, -engine.INF, engine.INF, 0, ctx)


class IterativeDeepeningTest(unittest.TestCase):
    def test_best_move_stops_iterating_when_time_expires_between_depths(self):
        # time.monotonic()を「開始時刻(0.0)→以降は常に期限超過(1000.0)」に固定し、
        # depth=1完了直後のループ末尾チェックで即座に打ち切られることを検証する。
        # _search_rootの呼び出し回数が1回だけなら、depth=5を要求しても2深さ目に
        # 進んでいないことの証拠になる。
        call_count = {"n": 0}
        original_search_root = engine._search_root

        def spy(*args, **kwargs):
            call_count["n"] += 1
            return original_search_root(*args, **kwargs)

        times = iter([0.0] + [1000.0] * 20)
        with mock.patch("engine._search_root", side_effect=spy), \
                mock.patch("engine.time.monotonic", side_effect=lambda: next(times)):
            engine.best_move(engine.STARTPOS, 5, timeout_seconds=10)

        self.assertEqual(call_count["n"], 1)


class DeadlineFallbackTest(unittest.TestCase):
    """締切に間に合わない場合の応答を固定する。"""

    def test_returns_a_move_even_if_first_depth_misses_deadline(self):
        """深さ1が打ち切られても、合法手を返す。"""
        # 空行を返すと Java 側は別の Python コマンドで探索をやり直してしまう
        with mock.patch("engine._search_root", side_effect=engine._SearchTimeout):
            move = engine.best_move(engine.STARTPOS, 3, timeout_seconds=1)

        self.assertIn(move, engine.legal_moves_uci(engine.STARTPOS))


class SearchTest(unittest.TestCase):
    def test_finds_mate_in_one(self):
        # バックランクメイト: Ra1-a8# が唯一の詰み
        fen = "6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1"
        self.assertEqual(engine.best_move(fen, 2), "a1a8")

    def test_captures_hanging_queen(self):
        # e4 のポーンが無防備の黒クイーン d5 を取る exd5 が最善
        fen = "7k/8/8/3q4/4P3/8/8/7K w - - 0 1"
        self.assertEqual(engine.best_move(fen, 2), "e4d5")

    def test_best_move_is_legal(self):
        for fen in (engine.STARTPOS,
                    "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"):
            move = engine.best_move(fen, 2)
            self.assertIn(move, engine.legal_moves_uci(fen))

    def test_alpha_beta_matches_plain_minimax(self):
        # alpha-beta 枝刈りはルート評価値を変えてはならない
        cases = [
            (engine.STARTPOS, 2),
            (engine.STARTPOS, 3),
            ("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 2),
            ("7k/8/8/3q4/4P3/8/8/7K w - - 0 1", 3),
        ]
        for fen, depth in cases:
            pruned = engine.search_value(fen, depth)
            reference = full_negamax(engine.parse_fen(fen), depth, 0)
            self.assertEqual(pruned, reference, msg=f"{fen} depth {depth}")


class StalemateTest(unittest.TestCase):
    # 白キングh1・黒クイーンf2・黒キングa8。白番だが王手はされておらず合法手が0の
    # ステイルメイト局面（g1・g2・h2はすべてクイーンに攻撃されている）
    STALEMATE_FEN = "k7/8/8/8/8/8/5q2/7K w - - 0 1"

    def test_negamax_returns_zero_on_stalemate(self):
        self.assertEqual(engine.search_value(self.STALEMATE_FEN, 2), 0)

    def test_best_move_returns_none_on_stalemate(self):
        self.assertIsNone(engine.best_move(self.STALEMATE_FEN, 2))


class HalfmoveClockTest(unittest.TestCase):
    """50手ルールの手数は、ポーンの移動と駒取りで0に戻り、それ以外の手で1増える。"""

    # 白: Ke1, Ra1, Pe2 / 黒: Ke8, ra8
    FEN = "r3k3/8/8/8/8/8/4P3/R3K3 w - - 10 30"

    def halfmove_after(self, uci):
        """FEN の局面で uci の手を指した後のハーフムーブ数を返す。"""
        state = engine.parse_fen(self.FEN)
        move = next(m for m in engine.legal_moves(state) if engine.move_to_uci(m) == uci)
        return engine.make_move(state, move).halfmove

    def test_quiet_move_advances_clock(self):
        """駒取りもポーンの移動もない手は、手数を1増やす。"""
        self.assertEqual(self.halfmove_after("e1d1"), 11)

    def test_pawn_move_resets_clock(self):
        """ポーンの移動は、手数を0に戻す。"""
        self.assertEqual(self.halfmove_after("e2e4"), 0)

    def test_capture_resets_clock(self):
        """駒取りは、手数を0に戻す。"""
        self.assertEqual(self.halfmove_after("a1a8"), 0)


class FiftyMoveRuleTest(unittest.TestCase):
    """手数が100に達した局面は、駒得があっても引き分けとして評価する。"""

    def test_quiet_moves_at_clock_99_are_drawn(self):
        """100手目に達する静かな手の先は、駒得でも引き分けと評価する。"""
        # 白はクイーン得だが、取る駒もポーンも無いのでどの手でも100手目になる
        self.assertEqual(engine.search_value("4k3/8/8/8/8/8/8/3QK3 w - - 99 80", 2), 0)

    def test_checkmate_on_the_hundredth_halfmove_wins(self):
        """100手目の手が詰みなら、引き分けではなく詰みと評価する。"""
        # Ra8 の詰みは100手目だが、詰みは50手ルールに優先する
        self.assertEqual(engine.search_value("6k1/5ppp/8/8/8/8/8/R5K1 w - - 99 80", 2), engine.MATE - 1)

    def test_transposition_table_separates_halfmove_clock(self):
        """手数が違う局面の置換表の値を使い回さない。"""
        # 同じ盤面でも手数が違えば評価が変わるため、置換表の値を使い回してはいけない
        tt = {}
        fen = "4k3/8/8/8/8/8/8/3QK3 w - - {} 80"
        fresh, late = (engine.parse_fen(fen.format(clock)) for clock in (0, 99))
        engine.negamax(fresh, 2, -engine.INF, engine.INF, 0, engine.SearchContext(tt, None))

        self.assertEqual(engine.negamax(late, 2, -engine.INF, engine.INF, 0, engine.SearchContext(tt, None)), 0)

    def test_best_move_resets_clock_when_winning(self):
        """優勢な側は、引き分けを避けて手数を数え直す手を選ぶ。"""
        # 手数99の優勢側は、引き分けになる手ではなくポーンを進めて数え直す
        self.assertEqual(engine.best_move("4k3/8/8/8/8/8/P7/3QK3 w - - 99 80", 2)[:2], "a2")


def after(fen, uci):
    """fen の局面で uci の手を指した後の State を返す。"""
    state = engine.parse_fen(fen)
    move = next(m for m in engine.legal_moves(state) if engine.move_to_uci(m) == uci)
    return engine.make_move(state, move)


def to_fen(state):
    """State の駒配置と手番を FEN にする（キャスリング権とアンパッサンが無い局面用）。"""
    rows = []
    for row in range(8):
        text = ''.join(state.board[row * 8 + col] or '1' for col in range(8))
        rows.append(re.sub('1+', lambda m: str(len(m.group())), text))
    return f"{'/'.join(rows)} {'w' if state.white_to_move else 'b'} - - {state.halfmove} 1"


class RepetitionTest(unittest.TestCase):
    """対局で3回目になる局面と、探索中に繰り返す局面は引き分けとして評価する。"""

    # 白はクイーン得。d1d2 の後の局面を繰り返しの対象にする
    WHITE_UP = "4k3/8/8/8/8/8/8/3QK3 w - - 8 40"
    REPEATED = "4k3/8/8/8/8/8/3Q4/4K3 b - - 9 40"

    def value(self, history):
        """REPEATED の局面を、history を経てきた対局の1手先として探索した値を返す。"""
        ctx = engine.SearchContext({}, None, history)
        return engine.negamax(after(self.WHITE_UP, "d1d2"), 1, -engine.INF, engine.INF, 1, ctx)

    def test_third_occurrence_is_drawn(self):
        """すでに2回現れた局面に戻ると、駒損の側から見ても引き分けになる。"""
        self.assertEqual(self.value([self.REPEATED, self.REPEATED]), 0)

    def test_second_occurrence_is_not_drawn(self):
        """1回現れただけの局面は引き分けにしない。"""
        self.assertNotEqual(self.value([self.REPEATED]), 0)

    def test_repetition_within_search_path_is_drawn(self):
        """探索している手順の中で同じ局面に戻ると引き分けになる。"""
        # 指した後の局面を、探索の手順ですでに通った局面として積んでおく
        ctx = engine.SearchContext({}, None)
        ctx.path.add(engine.zobrist_hash(engine.parse_fen(self.REPEATED)))

        self.assertEqual(
            engine.negamax(after(self.WHITE_UP, "d1d2"), 1, -engine.INF, engine.INF, 3, ctx), 0)

    def test_en_passant_square_without_capturer_is_the_same_position(self):
        """取れるポーンが無いアンパッサン対象は、局面の違いにしない（Java の判定と同じ）。"""
        key = lambda fen: engine.repetition_key(engine.parse_fen(fen))
        self.assertEqual(key("4k3/8/8/8/4P3/8/8/4K3 b - e3 0 1"), key("4k3/8/8/8/4P3/8/8/4K3 b - - 0 1"))
        self.assertNotEqual(key("4k3/8/8/8/3pP3/8/8/4K3 b - e3 0 1"), key("4k3/8/8/8/3pP3/8/8/4K3 b - - 0 1"))

    def test_winning_side_avoids_threefold(self):
        """優勢な側は、3回目になる手を選ばない。"""
        best = engine.best_move(self.WHITE_UP, 2)
        repeated = to_fen(after(self.WHITE_UP, best))

        self.assertNotEqual(engine.best_move(self.WHITE_UP, 2, history=[repeated, repeated]), best)

    def test_losing_side_takes_threefold(self):
        """劣勢な側は、3回目になる手で引き分けにする。"""
        fen = "4k3/8/8/8/8/8/8/3QK3 b - - 9 40"
        repeated = to_fen(after(fen, "e8e7"))

        self.assertEqual(engine.best_move(fen, 2, history=[repeated, repeated]), "e8e7")


def value_for_white(fen):
    """白番の局面 fen の静的評価値を返す。"""
    return engine.evaluate(engine.parse_fen(fen))


class EndgameKingTest(unittest.TestCase):
    """キングの評価は、盤上の駒が減るほど中央を高くする。"""

    def test_endgame_king_prefers_center(self):
        """ポーンだけの終盤では、中央のキングを隅のキングより高く評価する。"""
        self.assertGreater(value_for_white("7k/p7/8/8/4K3/8/P7/8 w - - 0 1"),
                           value_for_white("7k/p7/8/8/8/8/P7/6K1 w - - 0 1"))

    def test_middlegame_king_prefers_shelter(self):
        """駒が揃っている局面では、従来どおり隅に囲ったキングを高く評価する。"""
        self.assertGreater(value_for_white("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQ1RK1 w kq - 0 1"),
                           value_for_white("rnbqkbnr/pppppppp/8/8/4K3/8/PPPPPPPP/RNBQ1R2 w kq - 0 1"))

    def test_mop_up_rewards_king_near_lone_king(self):
        """裸のキングを追うときは、自分のキングが近いほど高く評価する。"""
        # c5 と c4 は終盤用の表の値が同じで、c5 の方が黒キング e8 に近い
        self.assertGreater(value_for_white("4k3/8/8/2K5/8/8/8/3Q4 w - - 0 1"),
                           value_for_white("4k3/8/8/8/2K5/8/8/3Q4 w - - 0 1"))


class MopUpSelfPlayTest(unittest.TestCase):
    """大駒だけで勝てる終盤は、難易度4の既定の深さで50手以内に詰ませる。"""

    def assert_mates(self, fen):
        """fen から双方をエンジンで指し、50手ルールが成立する前に詰むことを確かめる。"""
        history = []
        while len(history) < engine.FIFTY_MOVE_HALFMOVES:
            state = engine.parse_fen(fen)
            if not engine.legal_moves(state):
                self.assertTrue(engine.in_check(state), f"ステールメイト: {fen}")
                return
            best = engine.best_move(fen, 3, history=history)
            history.append(fen)
            fen = to_fen(after(fen, best))
        self.fail(f"50手以内に詰まない: {fen}")

    def test_mates_with_rook(self):
        """K+R 対 K を中央の配置から詰ませる。"""
        self.assert_mates("8/8/8/4k3/8/8/8/R3K3 w - - 0 1")

    def test_mates_with_queen(self):
        """K+Q 対 K を、裸のキングが隅にいる配置から詰ませる。"""
        self.assert_mates("7k/8/8/8/8/8/8/KQ6 w - - 0 1")

    def test_black_mates_with_queen(self):
        """黒が優勢な側でも同じように詰ませる。"""
        self.assert_mates("3qk3/8/8/8/4K3/8/8/8 b - - 0 1")


if __name__ == "__main__":
    unittest.main()
