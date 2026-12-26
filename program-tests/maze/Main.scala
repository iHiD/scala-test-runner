@main def main(): Unit =
  move()
  turnLeft()
  if canMove() then
    move()
  println("Finished")
