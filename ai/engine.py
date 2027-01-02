#!/usr/bin/env python3
"""自己完結型のチェスエンジン（難易度4の minimax + alpha-beta 用）。

Java の ChessGame から FEN を受け取り、合法手生成・評価・探索をすべて Python 側で
行って最善手を UCI 形式（例 ``e2e4`` / ``e7e8q``）で返す。Java のルール層には依存
しない（その代わり ``perft`` と Java↔Python 整合性テストで正しさを担保する）。

盤面のインデックス規約は Java 側に合わせる:
    sq = row * 8 + col,  row 0 = ランク8（最上段）, col 0 = ファイルa
    白駒は大文字 (KQRBNP)、黒駒は小文字 (kqrbnp)、空マスは None
"""
import random
import time
from collections import Counter

STARTPOS = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

# ---------------------------------------------------------------------------
# マス ⇄ 座標変換
# ---------------------------------------------------------------------------

def sq_to_uci(idx):
    """マスのインデックスを代数表記（例 ``e4``）に変換する。"""
    r, c = divmod(idx, 8)
    return chr(ord('a') + c) + str(8 - r)


def uci_to_idx(square):
    """代数表記（例 ``e4``）をマスのインデックスに変換する。"""
    col = ord(square[0]) - ord('a')
    rank = int(square[1])
    return (8 - rank) * 8 + col


# ---------------------------------------------------------------------------
# 局面（State）と FEN
# ---------------------------------------------------------------------------

class State:
    """探索対象の局面。盤面・手番・キャスリング権・アンパッサン対象を持つ。"""

    __slots__ = ("board", "castling", "ep", "fullmove", "halfmove", "white_to_move")

    def __init__(self, board, white_to_move, castling, ep, halfmove, fullmove):
        """盤面・手番・キャスリング権・アンパッサン対象・手数から局面を構築する。"""
        self.board = board                  # list[64] of char or None
        self.white_to_move = white_to_move  # bool
        self.castling = castling            # set of 'K','Q','k','q'
        self.ep = ep                        # en passant target square index or None
        self.halfmove = halfmove
        self.fullmove = fullmove


def parse_fen(fen):
    """FEN 文字列を {@link State} に変換する。"""
    parts = fen.split()
    board = [None] * 64
    row = 0
    col = 0
    for ch in parts[0]:
        if ch == '/':
            row += 1
            col = 0
        elif ch.isdigit():
            col += int(ch)
        else:
            board[row * 8 + col] = ch
            col += 1

    white_to_move = (parts[1] == 'w') if len(parts) > 1 else True
    castling = {c for c in parts[2] if c in "KQkq"} if len(parts) > 2 and parts[2] != '-' else set()
    ep = uci_to_idx(parts[3]) if len(parts) > 3 and parts[3] != '-' else None
    halfmove = int(parts[4]) if len(parts) > 4 else 0
    fullmove = int(parts[5]) if len(parts) > 5 else 1
    return State(board, white_to_move, castling, ep, halfmove, fullmove)


# ---------------------------------------------------------------------------
# 利き・移動の方向ベクトル
# ---------------------------------------------------------------------------

KNIGHT_OFFSETS = [(-2, -1), (-2, 1), (-1, -2), (-1, 2),
                  (1, -2), (1, 2), (2, -1), (2, 1)]
KING_OFFSETS = [(-1, -1), (-1, 0), (-1, 1), (0, -1),
                (0, 1), (1, -1), (1, 0), (1, 1)]
BISHOP_DIRS = [(-1, -1), (-1, 1), (1, -1), (1, 1)]
ROOK_DIRS = [(-1, 0), (1, 0), (0, -1), (0, 1)]
QUEEN_DIRS = BISHOP_DIRS + ROOK_DIRS

# キャスリング権を失わせるコーナー（ルークの原位置）
CASTLE_CORNERS = ((7 * 8 + 0, 'Q'), (7 * 8 + 7, 'K'),
                  (0 * 8 + 0, 'q'), (0 * 8 + 7, 'k'))


def is_attacked(state, sq, by_white):
    """マス ``sq`` が ``by_white`` 側の駒に攻撃されているかを返す。"""
    board = state.board
    r, c = divmod(sq, 8)

    # ポーンの利き: by_white のポーンは (r+1, c±1) から (r,c) を攻撃する
    pawn_row = r + 1 if by_white else r - 1
    if 0 <= pawn_row < 8:
        pawn_char = 'P' if by_white else 'p'
        for dc in (-1, 1):
            pc = c + dc
            if 0 <= pc < 8 and board[pawn_row * 8 + pc] == pawn_char:
                return True

    # ナイト
    knight_char = 'N' if by_white else 'n'
    for dr, dc in KNIGHT_OFFSETS:
        nr, nc = r + dr, c + dc
        if 0 <= nr < 8 and 0 <= nc < 8 and board[nr * 8 + nc] == knight_char:
            return True

    # キング
    king_char = 'K' if by_white else 'k'
    for dr, dc in KING_OFFSETS:
        nr, nc = r + dr, c + dc
        if 0 <= nr < 8 and 0 <= nc < 8 and board[nr * 8 + nc] == king_char:
            return True

    # ビショップ／クイーン（斜め）
    for dr, dc in BISHOP_DIRS:
        nr, nc = r + dr, c + dc
        while 0 <= nr < 8 and 0 <= nc < 8:
            p = board[nr * 8 + nc]
            if p is not None:
                if p.isupper() == by_white and p.upper() in ('B', 'Q'):
                    return True
                break
            nr += dr
            nc += dc

    # ルーク／クイーン（直線）
    for dr, dc in ROOK_DIRS:
        nr, nc = r + dr, c + dc
        while 0 <= nr < 8 and 0 <= nc < 8:
            p = board[nr * 8 + nc]
            if p is not None:
                if p.isupper() == by_white and p.upper() in ('R', 'Q'):
                    return True
                break
            nr += dr
            nc += dc

    return False


# ---------------------------------------------------------------------------
# 擬似合法手の生成
# ---------------------------------------------------------------------------

def _gen_pawn(state, idx, moves):
    """マス idx のポーンの擬似合法手（前進・2マス前進・斜め取り・アンパッサン・昇格）を moves に追加する。"""
    board = state.board
    white = state.white_to_move
    r, c = divmod(idx, 8)
    dr = -1 if white else 1
    start_row = 6 if white else 1
    promo_row = 0 if white else 7
    nr = r + dr

    # 前進
    if 0 <= nr < 8 and board[nr * 8 + c] is None:
        if nr == promo_row:
            for p in ('q', 'r', 'b', 'n'):
                moves.append((idx, nr * 8 + c, p))
        else:
            moves.append((idx, nr * 8 + c, None))
            # 2マス前進
            if r == start_row and board[(r + 2 * dr) * 8 + c] is None:
                moves.append((idx, (r + 2 * dr) * 8 + c, None))

    # 斜め取り（アンパッサン含む）
    for dc in (-1, 1):
        nc = c + dc
        if 0 <= nr < 8 and 0 <= nc < 8:
            tidx = nr * 8 + nc
            target = board[tidx]
            if target is not None and target.isupper() != white:
                if nr == promo_row:
                    for p in ('q', 'r', 'b', 'n'):
                        moves.append((idx, tidx, p))
                else:
                    moves.append((idx, tidx, None))
            elif tidx == state.ep and state.ep is not None:
                moves.append((idx, tidx, None))


def _gen_knight(state, idx, moves):
    """マス idx のナイトの擬似合法手（L字8方向）を moves に追加する。"""
    board = state.board
    white = state.white_to_move
    r, c = divmod(idx, 8)
    for dr, dc in KNIGHT_OFFSETS:
        nr, nc = r + dr, c + dc
        if 0 <= nr < 8 and 0 <= nc < 8:
            t = board[nr * 8 + nc]
            if t is None or t.isupper() != white:
                moves.append((idx, nr * 8 + nc, None))


def _gen_slider(state, idx, moves, dirs):
    """マス idx のスライディング駒の擬似合法手を、dirs で指定した方向ベクトルに沿って盤端か駒に当たるまで生成する。"""
    board = state.board
    white = state.white_to_move
    r, c = divmod(idx, 8)
    for dr, dc in dirs:
        nr, nc = r + dr, c + dc
        while 0 <= nr < 8 and 0 <= nc < 8:
            t = board[nr * 8 + nc]
            if t is None:
                moves.append((idx, nr * 8 + nc, None))
            else:
                if t.isupper() != white:
                    moves.append((idx, nr * 8 + nc, None))
                break
            nr += dr
            nc += dc


def _gen_king(state, idx, moves):
    """マス idx のキングの擬似合法手（周囲8方向・キャスリング）を moves に追加する。"""
    board = state.board
    white = state.white_to_move
    r, c = divmod(idx, 8)
    for dr, dc in KING_OFFSETS:
        nr, nc = r + dr, c + dc
        if 0 <= nr < 8 and 0 <= nc < 8:
            t = board[nr * 8 + nc]
            if t is None or t.isupper() != white:
                moves.append((idx, nr * 8 + nc, None))

    # キャスリング（キングが原位置にあるときのみ）
    row = 7 if white else 0
    if idx != row * 8 + 4:
        return
    opp = not white
    rook_char = 'R' if white else 'r'
    ks = 'K' if white else 'k'
    qs = 'Q' if white else 'q'

    if ks in state.castling and board[row * 8 + 5] is None and board[row * 8 + 6] is None \
            and board[row * 8 + 7] == rook_char \
            and not is_attacked(state, row * 8 + 4, opp) \
            and not is_attacked(state, row * 8 + 5, opp) \
            and not is_attacked(state, row * 8 + 6, opp):
        moves.append((idx, row * 8 + 6, None))

    if qs in state.castling and board[row * 8 + 3] is None and board[row * 8 + 2] is None \
            and board[row * 8 + 1] is None and board[row * 8 + 0] == rook_char \
            and not is_attacked(state, row * 8 + 4, opp) \
            and not is_attacked(state, row * 8 + 3, opp) \
            and not is_attacked(state, row * 8 + 2, opp):
        moves.append((idx, row * 8 + 2, None))


def generate_pseudo_moves(state):
    """自王が取られる手も含む擬似合法手をすべて生成する。"""
    moves = []
    board = state.board
    white = state.white_to_move
    for idx in range(64):
        piece = board[idx]
        if piece is None or piece.isupper() != white:
            continue
        pt = piece.upper()
        if pt == 'P':
            _gen_pawn(state, idx, moves)
        elif pt == 'N':
            _gen_knight(state, idx, moves)
        elif pt == 'B':
            _gen_slider(state, idx, moves, BISHOP_DIRS)
        elif pt == 'R':
            _gen_slider(state, idx, moves, ROOK_DIRS)
        elif pt == 'Q':
            _gen_slider(state, idx, moves, QUEEN_DIRS)
        elif pt == 'K':
            _gen_king(state, idx, moves)
    return moves


def make_move(state, move):
    """手を適用した新しい {@link State} を返す（元の state は変更しない）。"""
    frm, to, promo = move
    board = state.board[:]
    piece = board[frm]
    is_white = piece.isupper()
    pt = piece.upper()
    castling = set(state.castling)
    new_ep = None

    # 50手ルールの手数はポーンの移動と駒取りで数え直す（アンパッサンはポーンの移動に含まれる）
    halfmove = 0 if pt == 'P' or board[to] is not None else state.halfmove + 1
    board[to] = piece
    board[frm] = None

    if pt == 'P':
        # アンパッサンによる取り（斜めに ep ターゲットへ移動）
        if to == state.ep and state.ep is not None and (to % 8) != (frm % 8):
            cap_sq = (frm // 8) * 8 + (to % 8)
            board[cap_sq] = None
        # 2マス前進で ep ターゲットを設定
        if abs(to // 8 - frm // 8) == 2:
            mid_row = (to // 8 + frm // 8) // 2
            new_ep = mid_row * 8 + (frm % 8)
        # 昇格
        if promo is not None:
            board[to] = promo.upper() if is_white else promo.lower()

    elif pt == 'K':
        # キャスリング時のルーク移動
        if abs(to % 8 - frm % 8) == 2:
            row = frm // 8
            if to % 8 > frm % 8:
                rook_from, rook_to = row * 8 + 7, row * 8 + 5
            else:
                rook_from, rook_to = row * 8 + 0, row * 8 + 3
            board[rook_to] = board[rook_from]
            board[rook_from] = None
        if is_white:
            castling.discard('K')
            castling.discard('Q')
        else:
            castling.discard('k')
            castling.discard('q')

    elif pt == 'R':
        if is_white:
            if frm == 7 * 8 + 0:
                castling.discard('Q')
            elif frm == 7 * 8 + 7:
                castling.discard('K')
        else:
            if frm == 0 * 8 + 0:
                castling.discard('q')
            elif frm == 0 * 8 + 7:
                castling.discard('k')

    # コーナーのルークが取られた場合も対応するキャスリング権を失う
    for corner, right in CASTLE_CORNERS:
        if to == corner:
            castling.discard(right)

    fullmove = state.fullmove + (0 if state.white_to_move else 1)
    return State(board, not state.white_to_move, castling, new_ep, halfmove, fullmove)


def in_check(state):
    """手番側のキングが王手されているかを返す。"""
    white = state.white_to_move
    ksq = state.board.index('K' if white else 'k')
    return is_attacked(state, ksq, not white)


def legal_moves(state):
    """自王を王手に晒さない合法手のみを返す。"""
    white = state.white_to_move
    king_char = 'K' if white else 'k'
    result = []
    for mv in generate_pseudo_moves(state):
        nxt = make_move(state, mv)
        ksq = nxt.board.index(king_char)
        if not is_attacked(nxt, ksq, not white):
            result.append(mv)
    return result


def move_to_uci(move):
    """内部表現の手を UCI 文字列に変換する。"""
    frm, to, promo = move
    uci = sq_to_uci(frm) + sq_to_uci(to)
    if promo:
        uci += promo
    return uci


def legal_moves_uci(fen):
    """FEN の局面の合法手を UCI 文字列のリストで返す。"""
    state = parse_fen(fen)
    return [move_to_uci(m) for m in legal_moves(state)]


def perft(state, depth):
    """指定深さまでの合法手ノード数を数える（move-gen の正しさ検証用）。"""
    if depth == 0:
        return 1
    if depth == 1:
        return len(legal_moves(state))
    total = 0
    for mv in legal_moves(state):
        total += perft(make_move(state, mv), depth - 1)
    return total


def perft_fen(fen, depth):
    """FEN 文字列を起点に perft を実行する（テスト用の薄いラッパー）。"""
    return perft(parse_fen(fen), depth)


# ---------------------------------------------------------------------------
# 評価関数（マテリアル + ピーススクエアテーブル）
# ---------------------------------------------------------------------------

PIECE_VALUE = {'P': 100, 'N': 320, 'B': 330, 'R': 500, 'Q': 900, 'K': 20000}

# 以下の PST は Tomasz Michniewski の "Simplified Evaluation Function" に基づく。
# 白視点・row 0 = ランク8 で記述しており、黒駒は上下反転（mirror）して参照する。
_PST_PAWN = [
    0, 0, 0, 0, 0, 0, 0, 0,
    50, 50, 50, 50, 50, 50, 50, 50,
    10, 10, 20, 30, 30, 20, 10, 10,
    5, 5, 10, 25, 25, 10, 5, 5,
    0, 0, 0, 20, 20, 0, 0, 0,
    5, -5, -10, 0, 0, -10, -5, 5,
    5, 10, 10, -20, -20, 10, 10, 5,
    0, 0, 0, 0, 0, 0, 0, 0,
]
_PST_KNIGHT = [
    -50, -40, -30, -30, -30, -30, -40, -50,
    -40, -20, 0, 0, 0, 0, -20, -40,
    -30, 0, 10, 15, 15, 10, 0, -30,
    -30, 5, 15, 20, 20, 15, 5, -30,
    -30, 0, 15, 20, 20, 15, 0, -30,
    -30, 5, 10, 15, 15, 10, 5, -30,
    -40, -20, 0, 5, 5, 0, -20, -40,
    -50, -40, -30, -30, -30, -30, -40, -50,
]
_PST_BISHOP = [
    -20, -10, -10, -10, -10, -10, -10, -20,
    -10, 0, 0, 0, 0, 0, 0, -10,
    -10, 0, 5, 10, 10, 5, 0, -10,
    -10, 5, 5, 10, 10, 5, 5, -10,
    -10, 0, 10, 10, 10, 10, 0, -10,
    -10, 10, 10, 10, 10, 10, 10, -10,
    -10, 5, 0, 0, 0, 0, 5, -10,
    -20, -10, -10, -10, -10, -10, -10, -20,
]
_PST_ROOK = [
    0, 0, 0, 0, 0, 0, 0, 0,
    5, 10, 10, 10, 10, 10, 10, 5,
    -5, 0, 0, 0, 0, 0, 0, -5,
    -5, 0, 0, 0, 0, 0, 0, -5,
    -5, 0, 0, 0, 0, 0, 0, -5,
    -5, 0, 0, 0, 0, 0, 0, -5,
    -5, 0, 0, 0, 0, 0, 0, -5,
    0, 0, 0, 5, 5, 0, 0, 0,
]
_PST_QUEEN = [
    -20, -10, -10, -5, -5, -10, -10, -20,
    -10, 0, 0, 0, 0, 0, 0, -10,
    -10, 0, 5, 5, 5, 5, 0, -10,
    -5, 0, 5, 5, 5, 5, 0, -5,
    0, 0, 5, 5, 5, 5, 0, -5,
    -10, 5, 5, 5, 5, 5, 0, -10,
    -10, 0, 5, 0, 0, 0, 0, -10,
    -20, -10, -10, -5, -5, -10, -10, -20,
]
_PST_KING = [
    -30, -40, -40, -50, -50, -40, -40, -30,
    -30, -40, -40, -50, -50, -40, -40, -30,
    -30, -40, -40, -50, -50, -40, -40, -30,
    -30, -40, -40, -50, -50, -40, -40, -30,
    -20, -30, -30, -40, -40, -30, -30, -20,
    -10, -20, -20, -20, -20, -20, -20, -10,
    20, 20, 0, 0, 0, 0, 20, 20,
    20, 30, 10, 0, 0, 10, 30, 20,
]
# 終盤のキングは狙われにくくなる代わりに戦力になるため、中央ほど高くする
_PST_KING_ENDGAME = [
    -50, -40, -30, -20, -20, -30, -40, -50,
    -30, -20, -10, 0, 0, -10, -20, -30,
    -30, -10, 20, 30, 30, 20, -10, -30,
    -30, -10, 30, 40, 40, 30, -10, -30,
    -30, -10, 30, 40, 40, 30, -10, -30,
    -30, -10, 20, 30, 30, 20, -10, -30,
    -30, -30, 0, 0, 0, 0, -30, -30,
    -50, -30, -30, -30, -30, -30, -30, -50,
]
PST = {'P': _PST_PAWN, 'N': _PST_KNIGHT, 'B': _PST_BISHOP,
       'R': _PST_ROOK, 'Q': _PST_QUEEN, 'K': _PST_KING}

# 終盤の度合いを測る駒の重み。開始局面の合計が MAX_PHASE になる
PHASE_WEIGHT = {'N': 1, 'B': 1, 'R': 2, 'Q': 4}
MAX_PHASE = 24
# 裸のキングを詰ませに行くための加点。端への追い込みを、自キングの接近より優先する
MOP_UP_EDGE_WEIGHT = 20
MOP_UP_KING_DISTANCE_WEIGHT = 10


def _king_score(view, phase):
    """キングの位置の価値を返す。view は自分側を下にしたマス、phase は終盤の度合い。"""
    return (_PST_KING[view] * phase + _PST_KING_ENDGAME[view] * (MAX_PHASE - phase)) // MAX_PHASE


def _mop_up_bonus(board, winner_is_white):
    """裸のキングを追う側の加点を返す。端に追い込むほど、両キングが近いほど高い。

    詰みは探索の深さより遠く、材料と位置の表だけでは手が進まないため。
    """
    winner_row, winner_col = divmod(board.index('K' if winner_is_white else 'k'), 8)
    loser_row, loser_col = divmod(board.index('k' if winner_is_white else 'K'), 8)
    from_center = max(3 - loser_row, loser_row - 4) + max(3 - loser_col, loser_col - 4)
    king_distance = abs(winner_row - loser_row) + abs(winner_col - loser_col)
    return MOP_UP_EDGE_WEIGHT * from_center + MOP_UP_KING_DISTANCE_WEIGHT * (14 - king_distance)


def evaluate(state):
    """手番側から見た局面の静的評価値を返す（正＝手番側有利）。

    キングの位置の価値は、残っている駒の量に応じて序中盤用と終盤用の表を混ぜる。
    """
    white_total = 0
    black_total = 0
    phase = 0
    white_king = black_king = None
    board = state.board
    for sq in range(64):
        p = board[sq]
        if p is None:
            continue
        pt = p.upper()
        value = PIECE_VALUE[pt]
        phase += PHASE_WEIGHT.get(pt, 0)
        # 黒駒は表を上下反転して参照する
        view = sq if p.isupper() else (7 - (sq // 8)) * 8 + (sq % 8)
        if pt == 'K':
            # 混ぜる割合は全駒を数えてから決まるため、位置だけ控える
            if p.isupper():
                white_king = view
            else:
                black_king = view
        else:
            value += PST[pt][view]
        if p.isupper():
            white_total += value
        else:
            black_total += value
    phase = min(phase, MAX_PHASE)
    score = white_total - black_total + _king_score(white_king, phase) - _king_score(black_king, phase)
    # 合計がキングの価値だけなら裸のキング。詰ませる側にはクイーンかルークが要る
    if black_total == PIECE_VALUE['K'] and ('Q' in board or 'R' in board):
        score += _mop_up_bonus(board, True)
    elif white_total == PIECE_VALUE['K'] and ('q' in board or 'r' in board):
        score -= _mop_up_bonus(board, False)
    return score if state.white_to_move else -score


# ---------------------------------------------------------------------------
# Zobristハッシュ（置換表のキー生成）
# ---------------------------------------------------------------------------

# 固定シードで再現性を確保する（テストや再現デバッグのため実行のたびに変わらない）。
# ハッシュキー生成用であり暗号学的用途ではないため、標準の random で問題ない。
_ZOBRIST_RNG = random.Random(0xC0FFEE)  # nosec B311
_ZOBRIST_PIECE_CHARS = "PNBRQKpnbrqk"
ZOBRIST_PIECE = {ch: [_ZOBRIST_RNG.getrandbits(64) for _ in range(64)]
                 for ch in _ZOBRIST_PIECE_CHARS}
ZOBRIST_SIDE = _ZOBRIST_RNG.getrandbits(64)
ZOBRIST_CASTLING = {c: _ZOBRIST_RNG.getrandbits(64) for c in "KQkq"}
ZOBRIST_EP_FILE = [_ZOBRIST_RNG.getrandbits(64) for _ in range(8)]


def zobrist_hash(state):
    """局面のZobristハッシュを返す（置換表のキーに使う）。

    手番・キャスリング権・アンパッサン対象が異なれば同一の駒配置でも異なる局面
    として扱う必要があるため、盤面だけでなくこれらも合成する。
    """
    h = 0
    board = state.board
    for sq in range(64):
        p = board[sq]
        if p is not None:
            h ^= ZOBRIST_PIECE[p][sq]
    if not state.white_to_move:
        h ^= ZOBRIST_SIDE
    for c in state.castling:
        h ^= ZOBRIST_CASTLING[c]
    if state.ep is not None:
        h ^= ZOBRIST_EP_FILE[state.ep % 8]
    return h


def tt_key(state):
    """置換表のキーを返す。

    同じ盤面でもハーフムーブ数で評価が変わる（50手ルール）ため、ハッシュに手数を添える。
    """
    return zobrist_hash(state), state.halfmove


def repetition_key(state):
    """千日手の判定で同じ局面かを比べるキーを返す。

    アンパッサン対象は実際に取れる場合だけ区別する（FIDE 9.2.3）。2マス前進の直後は
    常に対象マスが設定されるため、そのままだと同じ局面への復帰を数え損ねる。
    """
    key = zobrist_hash(state)
    if state.ep is not None and not any(
            to == state.ep and state.board[frm].upper() == 'P' for frm, to, _promo in legal_moves(state)):
        key ^= ZOBRIST_EP_FILE[state.ep % 8]
    return key


# ---------------------------------------------------------------------------
# 探索（negamax + alpha-beta）
# ---------------------------------------------------------------------------

MATE = 1_000_000
# 50手ルールが成立するハーフムーブ数
FIFTY_MOVE_HALFMOVES = 100
INF = 10_000_000
# 詰みスコア（±(MATE - ply)）かどうかの判定しきい値。探索 ply がこれを超えることはない
MATE_THRESHOLD = MATE - 1000


def score_to_tt(score, ply):
    """スコアを置換表に格納する形へ変換する。

    詰みスコアは「根からの詰み手数」(-MATE + ply) を含むため、そのまま格納すると、
    後で別の ply から同じ局面を引いたときに詰みまでの手数が食い違う。
    格納時に「この局面からの詰み手数」へ正規化し、読み出し時に score_from_tt で現在の ply へ戻す。
    """
    if score > MATE_THRESHOLD:
        return score + ply
    if score < -MATE_THRESHOLD:
        return score - ply
    return score


def score_from_tt(score, ply):
    """置換表から読み出したスコアを、現在の ply 基準の値へ戻す（score_to_tt の逆変換）。"""
    if score > MATE_THRESHOLD:
        return score - ply
    if score < -MATE_THRESHOLD:
        return score + ply
    return score


def _order_key(state, move):
    """ムーブオーダリング用のスコア（取り・昇格を優先して枝刈り効率を上げる）。"""
    frm, to, promo = move
    board = state.board
    score = 0
    victim = board[to]
    if victim is not None:
        score += 10 * PIECE_VALUE[victim.upper()] - PIECE_VALUE[board[frm].upper()]
    if promo:
        score += PIECE_VALUE[promo.upper()]
    return score


def _is_tactical(state, move):
    """静止探索で辿るべき手（駒取り・アンパッサン・昇格）かどうかを返す。"""
    _frm, to, promo = move
    if state.board[to] is not None:
        return True
    if state.ep is not None and to == state.ep:
        return True
    return bool(promo)


def quiescence(state, alpha, beta, ctx=None):
    """静止探索（stand-pat 付き negamax）。

    depth 0 で static eval に打ち切ると、駒の取り合いの途中（水平線）で
    評価してしまい「損な駒交換」を「得」と誤認識する（水平線効果）。
    取り合い・昇格が尽きる（静止した）局面まで駒取りのみを延長探索する。
    各再帰は実際に駒を取る手のみを辿るため、盤上の駒数が単調減少し
    有限回で必ず終端する。

    ctx（SearchContext）を渡すと各ノードで時間予算を確認する。駒取りが深く連鎖する
    局面では静止探索だけで時間が伸び、反復深化の内部締切（timeout の90%）を
    超過しうるため。ctx が None の場合は時間制限なし。
    """
    if ctx is not None:
        ctx.check_time()
    stand_pat = evaluate(state)
    if stand_pat >= beta:
        return beta
    alpha = max(alpha, stand_pat)

    moves = [m for m in legal_moves(state) if _is_tactical(state, m)]
    moves.sort(key=lambda m: _order_key(state, m), reverse=True)
    for mv in moves:
        score = -quiescence(make_move(state, mv), -beta, -alpha, ctx)
        if score >= beta:
            return beta
        alpha = max(alpha, score)
    return alpha


# 置換表(tt)エントリの flag。alpha-beta の打ち切りにより格納時点の値が
# 「真の値」なのか「上下限」なのかが変わるため区別する（標準的な手法）。
TT_EXACT = 0
TT_LOWERBOUND = 1
TT_UPPERBOUND = 2


class _SearchTimeout(Exception):
    """反復深化の時間予算超過を示す内部例外（呼び出し側でキャッチしそのイテレーションを破棄する）。"""


class SearchContext:
    """1回の探索（反復深化の全イテレーションを含む）を通じて共有する状態。"""

    __slots__ = ("deadline", "history", "nodes", "path", "tt")

    def __init__(self, tt, deadline, history=()):
        """置換表 tt と探索の締め切り時刻 deadline（time.monotonic() 基準）を保持する。

        history は現在の局面より前に対局で現れた局面の FEN。
        """
        self.tt = tt
        self.deadline = deadline
        self.nodes = 0
        self.history = Counter(repetition_key(parse_fen(fen)) for fen in history)
        # 探索の根から現在のノードまでに現れた局面
        self.path = set()

    def check_time(self):
        """一定ノード数ごとに時間切れを確認し、超過していれば例外を送出する。

        毎ノードで time.monotonic() を呼ぶとオーバーヘッドが無視できないため、
        1024ノードごと（ビットマスク判定）に間引いて確認する。
        """
        self.nodes += 1
        if self.deadline is not None and (self.nodes & 0x3FF) == 0 and time.monotonic() >= self.deadline:
            raise _SearchTimeout()


def negamax(state, depth, alpha, beta, ply, ctx):
    """negamax + alpha-beta。手番側から見た最善評価値を返す。

    ctx は置換表(ctx.tt: {tt_key(state): (depth, score, flag, best_move)})と
    時間予算を束ねた SearchContext。tt は1回の探索（1回の best_move/search_value
    呼び出し）を通じて使い回すことで、手順を入れ替えただけの同一局面
    （トランスポジション）の再探索を避ける。時間切れ時は _SearchTimeout を
    呼び出し元（反復深化ループ）まで伝播させ、当該イテレーションを破棄させる。
    """
    ctx.check_time()
    if state.halfmove >= FIFTY_MOVE_HALFMOVES:
        # 詰みは50手ルールに優先する
        if in_check(state) and not legal_moves(state):
            return -MATE + ply
        return 0
    position = repetition_key(state)
    # 対局で2回現れた局面に戻る（3回目）か、探索の手順内で繰り返せば千日手として引き分け
    if position in ctx.path or (ply > 0 and ctx.history[position] >= 2):
        return 0
    alpha_orig = alpha
    key = tt_key(state)
    entry = ctx.tt.get(key)
    tt_move = None
    if entry is not None:
        e_depth, e_score, e_flag, e_move = entry
        e_score = score_from_tt(e_score, ply)
        tt_move = e_move
        if e_depth >= depth:
            if e_flag == TT_EXACT:
                return e_score
            elif e_flag == TT_LOWERBOUND:
                alpha = max(alpha, e_score)
            elif e_flag == TT_UPPERBOUND:
                beta = min(beta, e_score)
            if alpha >= beta:
                return e_score

    moves = legal_moves(state)
    if not moves:
        if in_check(state):
            return -MATE + ply   # 王手で合法手なし＝詰み（早い詰みほど評価が悪い）
        return 0                  # ステールメイト（引き分け）
    if depth == 0:
        return quiescence(state, alpha, beta, ctx)

    # TTに記録された前回の最善手があれば手順序付けで最優先にする
    moves.sort(key=lambda m: (m == tt_move, _order_key(state, m)), reverse=True)
    best = -INF
    best_move_found = None
    ctx.path.add(position)
    try:
        for mv in moves:
            score = -negamax(make_move(state, mv), depth - 1, -beta, -alpha, ply + 1, ctx)
            if score > best:
                best = score
                best_move_found = mv
            alpha = max(alpha, best)
            if alpha >= beta:
                break
    finally:
        ctx.path.discard(position)

    if best <= alpha_orig:
        flag = TT_UPPERBOUND
    elif best >= beta:
        flag = TT_LOWERBOUND
    else:
        flag = TT_EXACT
    ctx.tt[key] = (depth, score_to_tt(best, ply), flag, best_move_found)
    return best


def search_value(fen, depth):
    """ルート局面の探索評価値を返す（alpha-beta 検証用）。"""
    state = parse_fen(fen)
    return negamax(state, depth, -INF, INF, 0, SearchContext({}, None))


def _search_root(state, moves, depth, ctx):
    """ルート局面で全合法手を評価し、最善手を返す（反復深化1イテレーション分）。"""
    best = None
    best_score = -INF
    alpha = -INF
    for mv in moves:
        score = -negamax(make_move(state, mv), depth - 1, -INF, -alpha, 1, ctx)
        if score > best_score:
            best_score = score
            best = mv
        alpha = max(alpha, best_score)
    return best


def best_move(fen, depth, timeout_seconds=None, history=()):
    """FEN の局面で最善手を UCI 文字列で返す。合法手が無ければ None。

    history は現在の局面より前に対局で現れた局面の FEN（千日手の判定に使う）。

    深さ1から depth まで反復深化(iterative deepening)で探索する。
    timeout_seconds 指定時は時間予算の90%を内部の締切とし（Java側の外部killより
    先に自発的に打ち切るための安全マージン）、締切を過ぎたら最後に完了した深さの
    最善手を返す。timeout_seconds 省略時は無制限に depth まで探索する
    （置換表・手順序付けの再利用による高速化のみが目的で、結果は変わらない）。
    """
    state = parse_fen(fen)
    moves = legal_moves(state)
    if not moves:
        return None

    deadline = (time.monotonic() + timeout_seconds * 0.9) if timeout_seconds else None
    tt = {}
    moves.sort(key=lambda m: _order_key(state, m), reverse=True)
    # 深さ1すら締切に間に合わない場合に備え、手順序付けで先頭の手を初期値にする
    best_uci = move_to_uci(moves[0])

    for current_depth in range(1, depth + 1):
        ctx = SearchContext(tt, deadline, history)
        ctx.path.add(repetition_key(state))
        try:
            iteration_best = _search_root(state, moves, current_depth, ctx)
        except _SearchTimeout:
            break
        best_uci = move_to_uci(iteration_best)
        moves.remove(iteration_best)
        moves.insert(0, iteration_best)
        if deadline is not None and time.monotonic() >= deadline:
            break

    return best_uci
