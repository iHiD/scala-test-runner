def walk(count: Int): Int =
  var moved = 0
  for i <- 0 until count do
    move()
    moved += 1
  moved

def turnAround(): Unit =
  turnLeft()
  val facing = "back\tagain"

@main def main(): Unit =
  var total = walk(2)
  turnAround()
  total = total + 1
  val seen = List(1, 2)
