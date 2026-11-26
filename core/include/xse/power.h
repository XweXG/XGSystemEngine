#pragma once

#include <string>

namespace xse {

// 1=高性能、2=平衡、3=节能；返回是否成功
bool setPowerPlan(int kind, std::string& err);

// 返回当前方案：1/2/3，识别不了返回 0
int queryPowerPlan(std::string& err);

// 当前方案显示名（自定义计划也能读到名字）
std::string activePowerPlanName(std::string& err);

} // namespace xse
