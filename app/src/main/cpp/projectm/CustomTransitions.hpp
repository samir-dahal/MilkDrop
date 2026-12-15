#pragma once

#include <filesystem>
#include <string>
#include <vector>

namespace milkdrop {

auto FindCustomTransitions(const std::string& directory) -> std::vector<std::filesystem::path>;
auto TranslateCustomTransition(const std::filesystem::path& path) -> std::string;

} // namespace milkdrop
