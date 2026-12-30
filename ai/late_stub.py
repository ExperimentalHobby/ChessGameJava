#!/usr/bin/env python3
"""AIPlayerの結合テスト用スタブ。

思考時間(timeout=1秒)を少し過ぎてから合法手 a7a6 を返す。
起動時間などで超過した応答を、AIPlayer が打ち切らずに採用することを検証する。
"""
import sys
import time


def main():
    """入力を読み切り、思考時間を少し過ぎてから固定の手を返す。"""
    sys.stdin.read()
    time.sleep(1.3)
    print("a7a6")


if __name__ == "__main__":
    main()
