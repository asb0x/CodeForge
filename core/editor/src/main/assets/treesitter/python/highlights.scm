(comment) @comment
(string) @string
(integer) @number
(float) @number
(true) @constant.builtin
(false) @constant.builtin
(none) @constant.builtin
(function_definition name: (identifier) @function)
(class_definition name: (identifier) @type)
(call function: (identifier) @function.call)
[
  "def" "class" "return" "if" "elif" "else" "for" "while"
  "break" "continue" "pass" "import" "from" "as" "with"
  "try" "except" "finally" "raise" "yield" "lambda" "in"
  "is" "not" "and" "or" "assert" "del" "global" "nonlocal"
] @keyword
