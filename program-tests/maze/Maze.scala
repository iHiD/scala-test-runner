def move(): Unit =
  Interop.exec("move")

def turnLeft(): Unit =
  Interop.exec("turn_left")

def turnRight(): Unit =
  Interop.exec("turn_right")

def canMove(): Boolean =
  Interop.exec("can_move") == "true"

def canTurnLeft(): Boolean =
  Interop.exec("can_turn_left") == "true"

def canTurnRight(): Boolean =
  Interop.exec("can_turn_right") == "true"
