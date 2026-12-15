#include "CustomTransitionApi.hpp"

#include <ProjectMCWrapper.hpp>

extern "C" PROJECTM_EXPORT void milkdrop_set_custom_transition_directory(projectm_handle instance, const char* directory)
{
    if (instance)
        reinterpret_cast<libprojectM::projectMWrapper*>(instance)->SetCustomTransitionDirectory(directory ? directory : "");
}
